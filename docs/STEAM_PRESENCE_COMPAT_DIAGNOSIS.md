# SaltSteamPlugin 歌曲状态不随切歌更新：原因检查

检查日期：2026-12-08。范围：本仓库当前源码、Windows / Steam Salt 1.20.0，以及 SaltSteamPlugin 3.3.1 源码（提交 `89232ab4ddcbfa9e149a868d416cd2be0edc1ae3`）。

## 结论

已复现歌词扩展之间的调用顺序兼容问题：本插件的 `OnlineLyricsExtension` 先返回在线歌词时，Salt 停止遍历后面的歌词扩展。如果 SaltSteamPlugin 排在后面，它的 `onBeforeLoadLyrics` 就不会执行，因而没有记录新歌曲，Steam 状态继续使用旧歌曲信息。

这是一条足以造成反馈现象的已验证路径。用户诊断文件确认宿主为 Salt 1.20.0、本插件为 1.0.12；尚未取得用户安装的 SaltSteamPlugin 版本及实际扩展顺序，不能据此排除同时存在 Steam 初始化等其他问题。

## 证据链

1. 本插件在 `plugin/src/main/java/io/github/yghfv/saltneri/plugin/OnlineLyricsExtension.java` 的 `onBeforeLoadLyrics` 返回 `OnlineLyrics.load(...)`。绑定有效且在线歌词加载成功时返回非 null 文本。
2. Salt 1.20.0 的 `com.xuncorp.voxzen.service.PlaybackService$loadLyrics$2.invokeSuspend` 遍历播放扩展，逐个调用旧接口 `updateLyrics`，为空时再调用 `onBeforeLoadLyrics`。任一返回非 null 后便退出循环。这不是向全部扩展广播歌曲变更的事件。
3. SaltSteamPlugin 的 `MainPluginExtension` 仅在 `onBeforeLoadLyrics` 调用 `setMediaItem(mediaItem)`，随后格式化歌曲信息并写入 Steam。源码见 [该提交的 MainPluginExtension.java](https://github.com/GaodaGG/SaltSteamPlugin/blob/89232ab4ddcbfa9e149a868d416cd2be0edc1ae3/src/main/java/com/gg/SaltSteamPlugin/MainPluginExtension.java)。
4. SaltSteamPlugin 的 `onLyricsLineUpdated` 和 `onPositionUpdated` 使用缓存的 `getMediaItem()`，不会重新取得当前歌曲。即使这些事件继续发生，也只会拼接旧歌曲标题。默认格式 `{artist} - {title}` 不含歌词或进度占位符，这两个事件会直接返回，不提交状态更新。

宿主字节码的关键分支如下，`253–254` 在结果非空时直接进入 `257`，跳过下一扩展：

```text
205: Iterator.hasNext
...
234: PlaybackExtensionPoint.updateLyrics
241: ifnonnull 253
247: PlaybackExtensionPoint.onBeforeLoadLyrics
253: aload_3
254: ifnull 205
257: ... 后续歌词处理
```

## 无窗口复现

复现运行的是安装包内真实的 `PlaybackService$loadLyrics$2`，配合本仓库实际 `OnlineLyricsExtension` 和 `OnlineLyrics`。只替换扩展注册表以控制顺序，用观察器模拟 SaltSteamPlugin 在 `onBeforeLoadLyrics` 缓存当前歌曲并返回 null 的行为；不调用 Steam，不启动播放器、音频引擎或桌面窗口，不读取用户账号。

| 条件 | 真实宿主执行结果 |
| --- | --- |
| 在线歌词扩展 → Steam 观察器；两首歌均有歌词 | 两首歌加载完成，Steam 歌曲回调 0 次，缓存停在旧歌曲 |
| Steam 观察器 → 在线歌词扩展 | Steam 歌曲回调 2 次，缓存从 Song A 更新为 Song B |
| 在线歌词扩展返回 null → Steam 观察器 | Steam 歌曲回调恢复执行 |

本地复现源文件位于忽略提交的 `.reference/steam-presence-audit/fixture/`。复现只验证宿主回调和歌曲缓存链路，没有验证真实 Steam 客户端的最终显示或网络传播时间。

## 修复方向与边界

1.0.13 已改用 API 推荐的 `onAfterLoadLyrics` 提供在线歌词，让宿主先完整走过没有提供歌词的前置扩展，包括 SaltSteamPlugin。真实宿主歌词加载协程回归覆盖两种扩展顺序、`saltneri://` 虚拟路径、封面占位 FLAC，以及注销绑定后的歌词撤销；逐字歌词和保存队列仍使用原有精确绑定。实现及验证见 [1.0.13 修复记录](STEAM_AUDIO_RECOVERY_1.0.13.md)。

SaltSteamPlugin 的长期改进方向是让歌曲状态同步独立于可被提前结束的歌词提供接口。单纯在进度回调中重复格式化现有 `mediaItem` 无法解决，因为缓存本身没有更新。仅改到 `onAfterLoadLyrics` 记录歌曲也不能解决：前面已取得歌词时，宿主不会进入后置歌词查找。

另外，SaltSteamPlugin 从 `MediaItem.path` 当作本地音频文件读取时长。本插件的路径可能是 `saltneri://...` 或只含封面元数据的 FLAC 占位文件，不能代表在线音频时长。这会使 `{duration}` 显示为 `00:00` 等错误值，但不是标题停在上一首的直接原因。

调整加载顺序只能在 Steam 扩展实际先执行时规避问题，不应把模组管理页面的显示顺序当作回调顺序保证。Steam 的更新节流可能带来短暂延迟，但无法让一个从未收到歌曲回调的扩展自动恢复正确歌曲信息。
