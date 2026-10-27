# 技术调研：屏幕坏区触控屏蔽

> 日期：2026-10-09 ｜ 结论已落进代码，本文件只记录「为什么这么做」。

---

## 1. 核心原理：怎么「屏蔽」一块区域的触摸

Android 没有「关掉屏幕某个区域触摸」的公开 API。可行且免 root 的做法只有一个：

> **在坏区上盖一个可触摸的悬浮窗（`TYPE_APPLICATION_OVERLAY`），把落进来的触摸事件消费掉。**

关键点：

| 点 | 说明 |
|---|---|
| 窗口类型 | `TYPE_APPLICATION_OVERLAY`（API 26+）。旧类型 `TYPE_PHONE` 在高版本行为不稳 |
| **必须「可触摸」** | 不设 `FLAG_NOT_TOUCHABLE`，否则窗口收不到触摸，谈不上吞掉 |
| **只挡自己的区域** | 设 `FLAG_NOT_TOUCH_MODAL`：窗口**外**的触摸照常透传给下层应用 |
| 消费方式 | 自定义 View 的 `onTouchEvent` 直接 `return true`（比依赖 flag 可靠，部分 ROM 上 `FLAG_NOT_TOUCHABLE` 仍会吃掉 DOWN） |
| 坐标 | `FLAG_LAYOUT_IN_SCREEN` + `Gravity.TOP|START`，`x/y` 以**整屏左上角**为原点（含状态栏），才能和「真机像素」对齐 |
| 透明但可触摸 | 背景设 `TRANSPARENT` 不影响触摸命中；窗口 `format=TRANSLUCENT` |

---

## 2. Android 12+ 的「不受信任的触摸事件」——会不会挡住我们？

**不会。** 这个机制只拦「**穿透**」：

- 触发条件：触摸要**穿过**一个来自其他应用、**不透明度 > 0.8** 的窗口传给下层应用时，系统丢弃该触摸
  （logcat 里是 `Untrusted touch due to occlusion by <pkg> (obscuring opacity = 1.00, maximum allowed = 0.80)`）。
- 例外：根视图 `GONE/INVISIBLE`、窗口 alpha = 0.0、以及「组合不透明度 ≤ 0.8」的悬浮窗，视为足够透明，允许穿透。
- `TYPE_APPLICATION_OVERLAY` 属于**不受信任**的窗口类型（`TYPE_ACCESSIBILITY_OVERLAY` 才是可信的）。

我们**不是穿透**：窗口自己就是触摸目标，`onTouchEvent` 返回 `true` 把它**消费**掉，事件根本不会往下去。
所以不受该限制影响。（顺带：万一某版本判定下层应用为目标的场景，反而是系统帮我们挡住——两种路径都达到「屏蔽」目的。）

调试用命令（需要时）：
```bash
adb shell am compat disable BLOCK_UNTRUSTED_TOUCHES com.touchguard.app   # 只对本应用关闭该机制
adb shell settings put global block_untrusted_touches 2                  # 2=开启(默认) 1=关但打日志 0=彻底关
```

---

## 3. 权限与前台服务（各版本要求）

| 版本 | 要求 |
|---|---|
| Android 6+ | `SYSTEM_ALERT_WINDOW` 走「跳系统设置页手动开」，不能用 `requestPermissions` 弹窗 |
| Android 8+ | 用 `TYPE_APPLICATION_OVERLAY` |
| Android 12+ | `SYSTEM_ALERT_WINDOW` 不再默认出现在权限列表，用户需搜索；通知栏起的 Service 受限 |
| Android 13+ | 通知需要运行时权限 `POST_NOTIFICATIONS`（拒绝也不影响前台服务运行，只是看不到通知） |
| **Android 14+** | **前台服务必须声明类型**。本工具用 `specialUse`：`android:foregroundServiceType="specialUse"` + `FOREGROUND_SERVICE_SPECIAL_USE` 权限 + 清单里用 `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE">` 说明用途 |

> 参考：Android 官方「前台服务类型」「不受信任的触摸事件」行为变更文档。

---

## 4. 系统状态栏 / 导航栏盖不住（硬限制）

- 系统状态栏在 **layer 151000**，普通应用悬浮窗最高 **111000**（`TYPE_APPLICATION_OVERLAY`）。
- 结论：坏区若正好在**可见的状态栏/导航栏**上，系统栏会先拿到触摸，我们盖不住；
  **应用进入全屏**（状态栏隐藏）时才能生效。已写进 README 的「已知限制」。

---

## 5. 竞品 / 参考实现

> 2026-10-09 补充了一轮「市面上有没有同类软件」的调研。结论：**有，但很少**，且几乎都集中在
> **第三方 APK 市场或开源仓库**——Google Play 上基本找不到（悬浮窗 + 前台服务类应用受商店政策限制）。

### 5.1 现成的同类应用

| 产品 | 形态 | 核心能力 | 短板 |
|---|---|---|---|
| **Partial Screen**（Andrii Ichenets，v1.18.0，仍在维护） | 第三方市场（Uptodown / Aptoide / CNET / Malavida），**未见 Google Play** | 手动圈区 + **自动检测**（明确要求检测期间不碰屏幕）；气泡双击锁全屏；圆角美化；可从文件预载区域；有针对三星/OPPO/小米/华为的后台保活指引 | **订阅制**——编辑工具、开机自启、区域数量、透明度、气泡锁都锁在订阅后；闭源 |
| **Block Touch in Broken Screen**（JITechApps，v7.0，Android 7+） | 第三方市场（Uptodown），**未见 Google Play** | 手动圈区 + **自动检测**；音量键/手势快速开关；区域管理器 | 要 **16 项权限**；闭源；国内论坛（right.com.cn）有人推荐过 |
| **Ghost Touch Blocker**（mhdzumair，GitHub，Kotlin，2025-12） | 开源仓库 | 死区绘制 + 热力图 + **自动建议区域**；按工具类型过滤（放行 S Pen / scrcpy） | 面向**三星**定制；策略是「屏蔽所有手指触摸」而非按区域精细屏蔽；**无明确开源许可证** |
| [Payton9000/TouchBlocker](https://github.com/Payton9000/TouchBlocker)（MIT，纯 Java） | 开源仓库 | 思路完全一致：坏点处盖透明悬浮窗吞触摸；坏点存成**面板相对比例**（旋转不跑位）；相邻点自动合并成矩形；空闲零开销 | 界面粗糙；无自动检测；无锁屏保护 |
| `avinash131992/touch-dead-zone` | 开源仓库 | 同类思路 | 早期项目，能力有限 |
| 三星 Good Lock「Edge Touch」 | 三星系统内置模块 | 屏蔽**屏幕边缘**误触 | 只针对边缘、三星专属，不能圈任意坏区 |
| 「屏幕工具箱」「Touch Protector」等 | 国内/通用 | **全屏**锁定触摸（防误触、看视频） | 做不到「只挡一块」 |
| Pocket Touch | **硬件**（蓝牙遥控器贴手机背面） | 绕开坏区操作 | 不是屏蔽，是替代输入 |
| InputBlocker（XDA，Magisk/KernelSU 模块） | root 模块 | 在 OS 输入层过滤鬼触，最彻底 | **需 root**，本项目定位免 root |

### 5.2 关键发现：我们的「静置检测」与业界做法一致

Partial Screen 与 Block Touch in Broken Screen 的**自动模式都明确要求「检测期间不要碰屏幕」**——
与本项目的「静置检测法」**思路完全相同**。这说明：

> 在 Android 免 root 的前提下，「创造一段没有正常操作的窗口」是**唯一**能可靠区分鬼触的办法。
> 不是我们绕了远路，而是这条路本来就只有这一条。

### 5.3 本项目的差异

**比同类强的地方**

- **免费、无广告、无订阅、无账号**（Partial Screen 把大量功能锁在订阅后）。
- **权限极简**：4 项（`SYSTEM_ALERT_WINDOW` / `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_SPECIAL_USE` /
  `POST_NOTIFICATIONS`），**不申请 INTERNET**（对比 Block Touch 要 16 项权限）→ 完全离线、可审计。
- **51 KB**（同类多为几 MB 起步，带统计/广告 SDK）。
- **编辑锁**（防鬼触改乱配置）——同类**都没做**，而这正是「一进界面配置就被改跑」的根因。
- **锁屏/熄屏自动暂停**（保证永远能解锁）——同类多靠用户自觉。
- **竖屏/横屏各存一套区域**，某一方向缺失时自动沿用另一方向。
- 源码在自己手里，可按需改（同类闭源）。

**比同类弱的地方（值得借鉴，尚未做）**

- 同类支持**多个坏区**（一条裂纹拆成几段），我们目前只有一个矩形。
- 同类有**音量键快速开关**（不用掏通知栏），我们只有磁贴 / 通知 / 应用内三条通道。
- 同类有圆角、透明度、气泡锁全屏等美化与附加功能。

**沿用自早期调研的结论**：

- 采用比例存储（换分辨率/显示大小不跑位）。
- 采用「窗口被动、不渲染动画」→ 空闲 CPU 0%。
- **不采用**「屏幕上拖动把手来调区域」：用户明确要求——鬼触会把把手拖乱，所以区域只在**设置界面**里调。

---

## 6. 自动检测坏区：为什么「被动监听」走不通（实测 + 查证）

目标：一边正常用手机，一边偷偷观察所有触摸，从中找出坏区。**结论：免 root 做不到。**
两条看起来可行的路都堵死了，下面是实测/查证记录。

### 6.1 `FLAG_WATCH_OUTSIDE_TOUCH` + `ACTION_OUTSIDE`（实测否决）

思路：给遮罩窗加 `FLAG_WATCH_OUTSIDE_TOUCH`，窗口外的每次触摸都会以 `ACTION_OUTSIDE` 送进来，
理论上带坐标（文档原文：「only the location of the first down」）。

**实测（本机 Android 16 / MIUI，用户手指点击）**：确实收到了事件，**但坐标全为 0**：

```
I TouchGuard: PROBE_OUTSIDE rawX=0.0 rawY=0.0 x=0.0 y=0.0 tool=1 t=227071694
```

即：只能知道「有人碰了屏幕」，**不知道碰在哪**。Android 12+ 出于防点击劫持把坐标抹掉了。
→ 定位不了坏区，方案废弃（探针已从代码移除）。

### 6.2 `AccessibilityService.onMotionEvent`（查证否决）

Android 14 新增 `AccessibilityServiceInfo.setMotionEventSources()` + `AccessibilityService.onMotionEvent()`，
官方文档原文：

> MotionEvents from sources in `AccessibilityServiceInfo#getMotionEventSources()` **are not sent to the rest of the system.**

也就是**会被无障碍服务吃掉**——一旦监听触摸屏，整个屏幕就没人能操作了。文档还说明：
若任一已启用服务使用了 `FLAG_REQUEST_TOUCH_EXPLORATION_MODE`，`onMotionEvent` 收不到触摸屏事件。
→ 不能做被动观察，废弃。

### 6.3 那还剩什么

**没有任何公开 API 能让应用「看见但不消费」别人的触摸**（`FLAG_NOT_TOUCHABLE` 收不到事件；
可触摸的窗口必然消费）。所以只能反过来设计：

> **静置检测**：既然无法在「用户正常操作」时分辨鬼触，那就创造一段「用户不操作」的时间——
> 全屏透明遮罩盖住 N 秒，请用户把手拿开。此时收到的**任何**触摸都必然是鬼触，
> 坐标清清楚楚，而且天然「排除了正常操作」。

代价是需要用户配合十几秒；收益是定位**准确**（没有误判来源）。这就是 v1.1 的实现（见 `DESIGN.md` §6）。
补充：市面同类产品（Partial Screen、Block Touch in Broken Screen）的自动模式**也是这个做法**
（明确要求检测期间不要碰屏幕）——见 §5.2。

---

## 7. 结论

技术路线成立、免 root、可离线。限制有三条：① 系统状态栏/导航栏盖不住；
② 各家 ROM 的后台清理（靠电池优化白名单 + 前台服务缓解）；
③ **无法被动监听触摸**，自动检测只能走「静置检测」（需要用户配合十几秒）。

竞品调研（§5）的补充结论：这条路**不是自创的偏方**——市面同类产品的原理与自动检测思路与我们一致，
但普遍存在**订阅收费、权限过多、闭源、不在正规商店**等短板；本项目的差异在于免费、4 项权限、
不联网、51 KB，以及同类都没做的**编辑锁**与**锁屏自动暂停**。
