<div align="center">

# Salt Extend Online

**在 Salt Player 中听 Bilibili、网易云、QQ 音乐、酷狗音乐和 Apple Music**

浏览、搜索、管理歌单，沿用 Salt 原生播放队列、音效与歌词页。

[![Steam 创意工坊](https://img.shields.io/badge/Steam-创意工坊-1b2838?logo=steam&logoColor=white)](https://steamcommunity.com/sharedfiles/filedetails/?id=3835352817)
[![下载模组](https://img.shields.io/badge/GitHub-下载模组-24292f?logo=github&logoColor=white)](https://github.com/YGHFv/Salt-Extend-Online/releases)
[![构建状态](https://github.com/YGHFv/Salt-Extend-Online/actions/workflows/build.yml/badge.svg?branch=main)](https://github.com/YGHFv/Salt-Extend-Online/actions/workflows/build.yml)

**1.0.32 · 开发预览** · Windows / Steam Salt 1.21.0

</div>

## 界面预览

实机截图，点击查看原图。

<table>
  <tr>
    <td width="50%" align="center">
      <a href="docs/images/bilibili-subscriptions.png"><img src="docs/images/bilibili-subscriptions.png" alt="Bilibili 订阅合集卡片与顶部平台快捷入口" width="100%"></a>
      <br><strong>Bilibili · 订阅合集</strong>
    </td>
    <td width="50%" align="center">
      <a href="docs/images/bilibili-search.png"><img src="docs/images/bilibili-search.png" alt="Bilibili 搜索结果、播放量与时长" width="100%"></a>
      <br><strong>Bilibili · 搜索</strong>
    </td>
  </tr>
  <tr>
    <td width="50%" align="center">
      <a href="docs/images/netease-discovery.png"><img src="docs/images/netease-discovery.png" alt="网易云发现歌单与 Salt 底部播放控制" width="100%"></a>
      <br><strong>网易云 · 发现歌单</strong>
    </td>
    <td width="50%" align="center">
      <a href="docs/images/plugin-settings.png"><img src="docs/images/plugin-settings.png" alt="Salt 原生模组设置中的侧栏、首页与音质选项" width="100%"></a>
      <br><strong>模组设置 · 侧栏与播放偏好</strong>
    </td>
  </tr>
</table>

## 主要功能

| 功能 | 说明 |
| --- | --- |
| 五平台浏览 | Bilibili / 网易云 / QQ 音乐 / 酷狗音乐发现、搜索、收藏；Apple Music 热门、搜索、资料库专辑和歌单 |
| 酷狗音乐在线接入 | KA Music API 服务接入，扫码登录、推荐歌单、搜索、歌单、原生播放与 KRC 逐字歌词 |
| QQ 个性化推荐 | 发现页增加每日推荐和猜你喜欢，登录后读取账号专属歌曲 |
| Apple Music 播放 | MusicKit 浏览器解码并将 PCM 交给 Salt 原生播放器，支持队列、音量、跳转和歌单；需要有效订阅 |
| 原生播放与歌单 | 双击播放、整单播放、插播、添加到 Salt 歌单，在线队列与歌单支持重启恢复 |
| 播放页视频 | B站曲目及带 MV 的网易云／QQ 歌曲支持视频；左键单击画面暂停／继续；指针静止 3 秒同时隐藏播放控件和右上角窗口按钮，移动恢复；底部保留原生整页展开／收起及动画，下一首有视频时自动续播 |
| 逐字歌词 | 网易云 YRC、QQ 音乐 QRC、酷狗音乐 KRC，兼容普通 LRC 与翻译，显示在 Salt 原生歌词页 |
| 列表与封面 | 卡片／单列／双列切换，歌曲列表右上角一键播放（猜你喜欢／私人 FM 播放当前已加载歌曲），合集搜索、排序、分页，列表及播放封面加载 |
| 音质与缓存 | B站 6 档、网易云 8 档、QQ 音乐 10 档、酷狗音乐 3 档；默认视频分辨率与自动降级，视频模式按实际队列预热当前及后三首的首尾数据，连续播放有限预读 |
| 界面设置 | 侧栏管理、自动换源、音质、代理设置、默认栏目分别进入二级页面，跟随 Salt 主题 |
| 逐源代理 | 五个平台默认使用 TUN 兼容直连，可分别切换到普通直连或系统 HTTP／SOCKS 代理，对新请求生效 |
| 平台收藏与订阅 | 歌曲右键收藏到当前平台歌单，已有歌曲置灰；歌单右键订阅或播放全部 |
| Bilibili 音频 | 直接粘贴 `bilibili.com/audio/au…` 或 UP 主空间链接浏览音频列表；支持排序、整单播放、原生歌词和远程收藏；有关联投稿的音频可同步观看进度，并在原生视频窗口播放对应音乐视频 |
| 自动换源 | 网易云、QQ 音乐、酷狗音乐、Apple Music 可独立启用 Bilibili 备用音源，保留原歌曲信息和歌词 |
| 播放记录上报 | 在模组配置的「播放记录上报」中分别开启网易云音乐和哔哩哔哩同步。两项默认关闭，需登录对应平台账号。 |
| 连续播放缓冲 | 播放读取按分段协调，慢速预加载不再锁住整首歌曲；Apple Music 连续内存缓冲并预热原生解码探测后的分段 |

## 安装与使用

1. 从 [Steam 创意工坊](https://steamcommunity.com/sharedfiles/filedetails/?id=3835352817) 订阅，或在 [Releases](https://github.com/YGHFv/Salt-Extend-Online/releases) 下载 `.spmod` 并导入 Salt 模组管理。
2. 启用模组并授予所需权限，包括 `CLASS_TRANSFORM`。更新后完整退出并重启 Salt，同 ID 旧版只保留一个启用实例。
3. 点击侧栏或顶部的 Bilibili / 网易云 / QQ 音乐 / 酷狗音乐入口，在平台页登录后浏览内容。双击曲目播放，右键可插播或加入 Salt 歌单。

网易云扫码和网易云／QQ「官方网页登录」需要 **Microsoft Edge**。登录使用独立临时浏览器环境，不读取日常浏览器已有账号；遇到平台风控时需在官方页面完成验证。

开启播放记录上报后，网易云歌曲在切歌或播完时结算，实际收听满 30 秒或播完且听过至少一半才上报。B 站曲目每播放 15 秒同步一次观看进度，暂停、切歌和播完时也会更新。B 站账号已暂停历史记录或无法确认该设置时，插件会跳过上报。自动换源按原曲所属平台记录，关闭同步后不会补传之前的收听。

Apple Music 入口支持热门、搜索、我的专辑和我的歌单；点击账号图标在独立 Edge 中登录后，双击歌曲进入 Salt 原生队列。播放使用后台私有 Edge 的 MusicKit 解码，PCM 音频交给 Salt 的 BASS 通道，使用 Salt 的音量、音效、暂停和进度控制。整单播放、插播和本地歌单保存沿用原生队列。需要有效 Apple Music 订阅；缺少 catalog ID 的资料库曲目不可点播。插件的 PCM 缓存有内存上限，Salt 的原生读取器另有临时 Range 文件；未启用持久音频缓存或后三首预下载。浏览器 PCM 到 BASS 已完成合成音频验证，订阅账号的实际歌曲播放仍待登录验收。

酷狗音乐接入使用参考项目的第三方 **KA Music API 服务**（`music.api.hoilai.cn`）。扫码后会保存该服务的 session ID，用于酷狗音乐账号、歌单和音轨请求；退出即撤销本地凭据。公开搜索与推荐可匿名浏览，播放可能要求扫码并完成平台验证。
音轨地址保留接口的原始协议：两个官方 `fs.youthandroid*.kugou.com` 音频节点使用 HTTP，其余地址使用 HTTPS；账号凭据仅发送至 HTTPS API。已验证三首真实酷狗音乐音轨经 Salt 原生解码器完整解码及进度跳转。

音质以当前账号的官方权限为准，只播放可访问的完整音轨，不提供试听替代、会员或风控绕过。B站搜索需要登录，网易云部分匿名接口也可能要求登录。

## 版本与兼容

**1.0.32** 为减少最小化时的后台播放卡顿，模组启用后临时关闭 Salt 原生「节能」，停用时恢复原设置。原本已关闭「节能」的用户无需调整。启用期间后台功耗可能增加。

**1.0.31** 优化在线列表的搜索、排序、连续滚动追加和封面加载。本地操作完成后立即更新页面，复用展示行与可见行样式，并减少封面轮询开销。尺寸合适的 JPEG/PNG 保留原始压缩数据，最终位图直接由 Skia 解码；合成 JPEG 480×480 的完整处理从 55.65 ms 降至 3.26 ms。布局切换的文字排版仍有优化空间，性能数据不包含真实网络下载。[性能与验证记录](docs/PERFORMANCE_RENDER_1.0.31.md)

**1.0.30** 修复在线歌曲加入本地歌单后，重新扫描时歌名变成哈希值、专辑显示为 `saved-online-tracks`、歌手和时长丢失的问题。启动时会根据已有的模组记录自动恢复受影响的歌曲。先播放再加入歌单时，也会补齐曲目列表提供的作者和时长。

**1.0.29** 修复 Salt 1.21.0 在线播放前的适配器启用失败（`ADAPTER_SETUP`）。

**1.0.28** 适配 Salt 1.21.0 的原生导航、侧栏、搜索、菜单及播放接口。

**1.0.27** QQ 音乐支持自动续期。网页播放地址缺失或对应音质的文件返回 404/410 时，已登录账号会尝试手机端接口。开启“记住登录”后，新凭据通过 Windows DPAPI 加密保存。[续期与播放回退说明](docs/QQMUSIC_RENEWAL_1.0.27.md)
**1.0.26** Bilibili 音频接入远程收藏和关联投稿视频。音频右键可收藏到 B 站收藏夹，收藏夹中的音频可直接播放并识别重复收藏。音频详情包含关联投稿时，按其 BVID／AV 和 CID 定位对应分 P，沿用「播放记录上报」开关、15 秒心跳与暂停／切歌／播完结算；音乐视频入口使用现有原生视频窗口，画面静音并跟随 Salt 音频进度、暂停和倍速。没有关联投稿或无法定位对应分 P 时不显示视频入口、不发送视频心跳；音频播放和收藏保持可用。已添加模拟接口与离屏原生会话回归，真实账号的收藏及历史记录入账待测试。

**1.0.25** 新增 Bilibili 音频适配：支持 `au<sid>` 曲目播放、UP 主空间音频列表（手机样式「视频／合集／音频」标签、方形封面、发布日期、播放量与时长）和音频歌词。搜索框可直接粘贴空间链接（如 `m.bilibili.com/space/396194`）或音频链接（`bilibili.com/audio/au18112`）；音频列表支持排序、播放全部、保存到本地歌单与插播，但不提供远程收藏和音乐视频。音频流沿用现有 B 站域名白名单与严格 Range 探测，不发送 Cookie、不绕过会员或试听限制；音频歌词仅对当前拥有且正在播放的曲目加载。

**1.0.24** 五个平台默认使用「TUN 兼容直连」，已保存的选择保持不变。此模式无需开启 TUN，可通过 Windows 有线或 Wi-Fi 网卡直接访问公网 IPv4 地址，减少 TUN 的 Fake-IP 对加载的影响。若当前网络不支持，可在「模组配置 → 代理设置」按平台切换到「直连（绕过代理）」或「使用系统代理」。

插件将平台域名交给阿里公共 DNS 解析，失败时尝试腾讯 DNSPod，均使用 HTTPS。解析请求不含平台 Cookie、路径或播放参数。此模式会让平台看到直连出口 IP，不修改系统路由或代理客户端配置。没有可用物理网卡或解析失败时请求会失败。强制接管流量的网络仍可能限制直连，Edge 网页登录和 MusicKit 播放不受此模式的网卡绑定控制。

**1.0.23** 新增「播放记录上报」配置页，可分别开启网易云音乐听歌记录和哔哩哔哩观看进度同步。两项默认关闭。已通过模拟请求和离屏界面测试，尚未用真实账号验证平台入账及排行。

**1.0.22** 修复 Windows 兼容模式下网易云登录的 `BROWSER_EXIT=0`：避免 Edge 自动重启丢失调试管道，仅为隔离浏览器移除继承的兼容层环境，并补强不同浏览器位数下的管道传递。普通环境和兼容模式下的真实隐藏 Edge 检查、网易云官方匿名设备准备均通过；CI 加入兼容模式回归。验证范围见 [Edge 登录修复](docs/EDGE_COMPAT_LOGIN_1.0.22.md)。

**1.0.21** 修复 Cookie 登录误报格式无效：兼容首尾及字段间的换行／制表符，忽略不相关 Cookie 的重复字段与分析数据，相同值的重复登录字段可接受，冲突值仍拒绝。区分格式、缺字段、字段冲突和取消／权限问题；拒绝异常粘贴后清空旧输入，避免误提交。账号仍须通过官方接口验证。验证范围见 [Cookie 登录修复](docs/COOKIE_LOGIN_FIX_1.0.21.md)。

**1.0.20** 启动时直接打开设置的首页，并在界面初始化期间加载所选平台。Bilibili 订阅复用刚恢复的登录校验，首批条目先显示，后续条目到达后补齐。双击已经预取的歌曲会复用其播放地址和音频缓存。队列后三首优先预取首尾，连续缺失的音频块合并下载，封面独立在后台加载。

**1.0.18** 适配原版 AMLL into SPW 1.1.0。播放 B 站曲目或分 P 时，可从封面下方原有的播放列表切歌。单独使用 Salt Extend 时沿用 Salt 的播放控件。大队列预加载改为按曲目 ID 直接查找，连续播放同一首时减少了封面文件读取。

**1.0.13** 修复与 Steam 丰富状态扩展同时启用时切歌信息不更新；修复自动恢复钩子安装失败、未知错误后停住的问题，补充流创建后的原生错误检测。音频增加有限内存窗口、后台缓存写入，并为慢速音频预读保留更合理的时限。详见 [Steam 状态、音频缓冲与错误恢复](docs/STEAM_AUDIO_RECOVERY_1.0.13.md)。

**1.0.9** 修复登录失败或过期后缺少退出及重试入口：错误页面可直接重新登录或退出登录，账号菜单在失败状态仍可打开；退出会清除模组保存的登录状态。详见 [登录失败恢复](docs/LOGIN_RECOVERY_1.0.9.md)。

**1.0.8** 适配 Salt 1.20.0，修复宿主升级后原生界面反射失败、模组入口无法安装。更新侧栏、搜索、设置、右键菜单、播放队列和视频窗口绑定，保留权限检查及卸载清理。详见 [Salt 1.20.0 适配](docs/SALT_1.20.0_COMPAT_1.0.8.md)。

**1.0.7** 修复启动恢复在线曲目时将封面占位 FLAC 当作音频准备而弹出“未知错误”：恢复选中曲目，手动播放时再准备在线音源。视频首次读取最多 512 KiB，小型头尾探测只下载请求范围；后台按当前及后三首预热首尾，避免完整长视频占用下载线程，并参考 PiliPlus 优先普通 CDN。原因与验证见 [启动错误与长视频加载修复](docs/STARTUP_VIDEO_FIX_1.0.7.md)。

**1.0.6** 修复网易云“私人雷达”打开时报 `NET_CONTENTS/RESPONSE`：兼容歌单歌曲中 `alg:null` 后重复返回算法字符串的格式，分页与完整队列保持原有校验。授权后优先安装平台入口，保存歌单、播放恢复、视频绑定与 Windows 媒体身份改在入口可用后后台准备；权限等待间隔从 1 秒缩短为 100 毫秒。后续准备不持有界面操作锁，停止先撤销当前实例，再排空后台工作，避免清理与发布形成循环等待。原因与验证见 [私人雷达与启用延迟修复](docs/ACTIVATION_LATENCY_FIX_1.0.6.md)。

**1.0.5** 修复网易云大尺寸封面空白，列表和播放封面分别请求 CDN 的 480／1024 像素版本。修复后台初始化仅检查一次权限／安装界面、失败后不自动重试的问题；启用后等待宿主授权状态就绪并有限重试，未授权或持续安装失败时显示提示。诊断日志新增权限状态、安装阶段、失败类别与尝试次数。详见 [封面与启用未生效修复](docs/COVER_ACTIVATION_FIX_1.0.5.md)。

**1.0.4** 第二轮检查进一步拆开视频原生命令、后台缓存撤销、Apple Music 浏览器／PCM 清理，以及保存歌曲和封面 I/O 与界面状态锁之间的等待。后台任务在发布前重新检查会话和取消状态；详见 [全量复查与等待链修复](docs/LOGIC_AUDIT_1.0.4.md)。

**1.0.3** 根据本机现场定位并修复原生窗口回调被回收后点击失效的问题，同时将视频读取／画面释放／句柄销毁按顺序放到后台，避免关闭视频阻塞界面；缓存上限、清理、撤销和停止的磁盘维护也避开界面线程。原因、扩大检查范围与验证见 [本机卡死与生命周期修复](docs/DEVICE_FREEZE_FIX_1.0.3.md)。已失效的原生回调需要完整退出并重启 Salt 才能恢复。

**1.0.2** 在模组配置最下面增加“导出诊断日志”，后台保存到用户目录下的 `Downloads\Salt-Extend-Diagnostics`。包含模组状态、两次线程快照和最近宿主日志中的异常类型／调用栈；Cookie、账户资料、令牌、地址及未知正文过滤为 `qqcookie` 等固定标记。脱敏策略和验证见 [诊断日志导出](docs/DIAGNOSTIC_EXPORT_1.0.2.md)。

**1.0.1** 修复翻页清理封面时同步断开慢连接阻塞界面线程的问题，合并请求定时线程；补齐视频分段缓存、分辨率降级及官方 CDN 备用地址处理。原因、PiliPlus 参考范围和验证见 [翻页卡顿与视频缓存](docs/VIDEO_CACHE_UI_FIX_1.0.1.md)。

**1.0.0** 修复模组更新／卸载后侧栏清理触发缺类异常、导致界面停止重组但快捷键仍有效的问题。宿主探测、歌单恢复准备、系统媒体身份注册和界面钩子安装改为后台初始化，减少安装模组后对 Salt 启动的阻塞；旧格式歌单恢复也减少重复文件检查。初始化期间打开设置会提示当前状态。原因、复现和验证范围见 [界面卡死与启动优化](docs/UI_STARTUP_FIX_1.0.0.md)。更新后需要完整退出并重新启动播放器。

同时包含 QQ 歌曲音频地址 404/410 的官方节点与音质降级、无专辑单曲的官方歌曲封面补齐，以及自动构建默认关闭置顶桌面测试窗口，详见 [播放与测试窗口修复及尚未解决的歌曲差异](docs/PLAYBACK_CI_FIX_0.9.11.md)。

0.9.10 的全界面点击修复见 [窗口点击修复](docs/WINDOW_INPUT_FIX_0.9.10.md)。视频胶囊背景同步隐藏与输入锁修复见 [0.9.9 修复记录](docs/VIDEO_INPUT_FIX_0.9.9.md)。0.9.8 的视频初始化和右上角按钮修复见 [宿主钩子修复](docs/VIDEO_HOOK_FIX_0.9.8.md)。菜单定位、标题栏注册与视频缓冲回收修复见 [0.9.6 修复记录](docs/MENU_VIDEO_FIX_0.9.6.md)。逐源代理、视频和切歌续播见 [0.9.5 功能说明](docs/PROXY_VIDEO_0.9.5.md)。视频流畅度见 [0.9.4 修复记录](docs/VIDEO_PACING_0.9.4.md)。MusicKit → PCM → Salt 的实现和实际订阅歌曲待验收状态见 [Apple Music 原生播放](docs/APPLE_NATIVE_0.8.51.md)。其他历史修复见 [更新记录](docs/HISTORY.md)。

实际回归基线为 **Windows / Steam Salt 1.21.0**。Salt 1.20.0 请使用插件 1.0.27，Salt 1.19.3 请使用插件 1.0.7。模组使用官方插件接口及部分原生 UI／播放内部绑定，按所需接口结构检查兼容性；未来宿主更新可能影响部分功能。

自动回归覆盖原生界面、播放生命周期、封面和登录协议，并验证本机独立 Edge 启动。远端用户账号风控、会员内容及真实连续发声仍需实机验证。

## 开发与文档

完整构建需要 Python 3、JDK 25、PowerShell 和合法安装的 Salt：

```powershell
./scripts/setup-native-ui.ps1
./scripts/build-local.ps1 -SaltHome 'D:\path\to\Salt Player for Windows' -JdkHome 'C:\path\to\jdk25' -Experimental
```

输出位于 `plugin/build/libs/`。提交到 `main` 后先运行 GitHub 离线回归，再由仓库专用 Windows runner 完整回归和打包；提升版本号后自动发布开发预览 Release。

[构建指南](docs/BUILD.md) · [自动发版](docs/SELF_HOSTED_RELEASE.md) · [架构](docs/ARCHITECTURE.md) · [更新记录](docs/HISTORY.md) · [反馈问题](https://github.com/YGHFv/Salt-Extend-Online/issues)

参考项目：[NeriPlayer](https://github.com/YGHFv/NeriPlayer) · [mygo-qyin](https://github.com/Amamiya23/mygo-qyin) · [MusicOne](https://github.com/HGODLK/MusicOne) · [MineRadio Apple Music Edition](https://github.com/FHJI-lgtm/MineRadio-Apple-Music-Specially-Customized-Edition) · [kgka Music](https://github.com/umr-xiaomai/kgka_Music_hl)。来源与许可见 [第三方声明](THIRD_PARTY_NOTICES.md)。
