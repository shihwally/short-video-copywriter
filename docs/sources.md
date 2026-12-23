# 影片來源與網路使用說明

[返回指南](guide.md) · [問題回報](https://github.com/shihwally/short-video-copywriter/issues/new?template=bug.yml)

下表沿用 2.1.0 的公開網址處理方式。2.1.2 保留這些入口，未逐一重測所有外部服務。網址辨識、查詢成功和存入相簿是不同階段。服務可用性會隨時變動。

新装默认使用「手机离线」。打开首页可以看到当前模式。已经装过本项目的人升级后会保留之前选择的模式和文案库。在「我的 → 运行模式」切换为「手机离线」，就可以不接电脑使用。

## 保存视频

1. 在来源应用里分享给「短视频文案」，或者把完整分享文字粘贴到「视频提取」。输入框里已经有网址时，粘贴新链接会替换原内容，点「撤销替换」可恢复。一次复制了多个网址，先按序号和平台选中具体作品。如果打开的是「链接转文字」，可点「用这个链接提取视频与图集」。
2. 选择「直接下载到相册」。应用先用手机连接原站。下载一条新链接时，手机需要能访问对应的网络服务。
3. 部分公开作品会出现一次性在线查询。确认页列出作品编号、规范化链接和接收站点。确认你有权保存且平台允许下载后，点「同意发送并下载」。取消后不会发起这一次辅助查询。只接受使用手机直连原站时，可以取消。
4. YouTube 短片可先试「YouTube 自动高清下载」。此项会使用 Krypt Media 及其处理方 OmegaTech。需要控制流量或下载较长的作品，可以改点「查询YouTube公开链接 · 选择画质」。手动方式使用 WebDownloader，默认优先 720p，可改为 480p 或 1080p。能拿到的分辨率取决于原片和服务，宽银幕影片保留原来的宽高比。切换方式须重新确认，不会把同一条链接自动转给不同站点。
5. 下载后打开系统相册中的「短视频文案」。安卓 10 及以后的相册视频目录为 `Movies/短视频文案`。文案库另存有工作副本。相册写入失败会有提示，工作副本仍可重新保存。

部分整段文件在传输数秒后会显示平均速度，文件大小已知时还会估算剩余时间。网速改变或重新连接会影响估算值。等待网站准备文件、核对音画、写入相册的时间另外计算。单个文件的手机处理上限为 1 GB。如果服务只提供过大的高清原片，或下载速度较慢，可重新打开分享链接，选手动方式的 480p。

来电、切换页面或临时网络不稳可能影响长文件的下载。应用仅对能核对来源和文件一致性的部分请求尝试恢复。取消时手机停止接收，已提交到第三方的任务可能仍会在对方服务器上继续。临时网络地址只用于当前任务。

如果小红书旧链接只跳到首页，手机不会下载首页的推荐视频。请从你有权保存的原笔记重新复制分享文字，在出错页面点「粘贴新分享链接」，核对后再次提交。原作品已下架或发布者未开放下载时，可使用自己已有的本地原片。

## 哪些内容离开手机

本项目的安卓客户端、管理后台和素材库可以自行维护。手机下载不要求电脑运行后台，也不调用原厂的解析接口。新分享链接始终需要可用网络。已保存在相册或文案库的视频可以断网播放。

手机直接读取公开网页时，来源网站会收到正常访问请求。下表列出的辅助服务只有在确认一条公开链接后才接收该链接或编号及网络地址。查询不会转交登录凭据、整段分享文案、聊天记录、私人素材或相册。已提交的链接、日志及临时文件由服务提供方管理。私密、仅限登录、加密、付费、已下架或关闭下载的内容不在本次可用性承诺内。网络路径、地区和站点政策变化都可能造成失败。

## 开源项目与线上依赖

| 平台 | 参考项目与实际连接 | 手机上做的检查 |
| --- | --- | --- |
| YouTube 自动高清 | 参考 [Krypt Media API](https://github.com/lux-krypt/krypt-media-api) 发布的公开接口。单独确认后，手机把所选链接发送至 `krypt-media-api.onrender.com`。服务使用 OmegaTech 处理视频，可能暂存文件。 | 要求缩略图路径中的作品编号与输入一致，只接受同一条目、同标题、同时长的 MP4。文件来自同一服务的本次附件，核对响应长度、文件名和音画时长后，在手机上写入相册需要的播放索引。 |
| YouTube 手动选择画质、TikTok | 从 [yt-dnl](https://github.com/midhunmanesh01-code/yt-dnl) 的实现找到 [WebDownloader v1 的公开文档](https://save.brianrianrehan.com/docs)。经单条同意可直接请求 `save.brianrianrehan.com`。该接口会暂存任务文件。 | 核对原帖编号、音画轨、时长和任务状态。只接收这次任务对应的文件并核实字节数。 |
| 微信视频号 | 沿用 [weixin-sph-resolver](https://github.com/hanqiusy/weixin-sph-resolver) 中公开分享的用法。可经 `v.mtotech.com` 查询，视频取自 `finder.video.qq.com`。 | 单独识别 `weixin.qq.com/sph/` 视频号链接。公众号文章提取另列一项，普通分享预览不计为视频号下载。 |
| X、Reddit | 使用 [FxEmbed](https://github.com/FxEmbed/FxEmbed) 的 `api.fxtwitter.com` 或 [reddit-download](https://github.com/Lachee/reddit-download) 的 `dl-reddit.com` 核实原帖。[Social Media Downloader](https://github.com/Vette1123/social-media-downloader) 的 `www.socialdownloader.space` 可提供文件。 | 双站查询要同时展示并确认接收方。核对原帖、文件来源和音画。支持在手机上合并同帖的独立音轨。 |
| Dailymotion | 通过 `downloader-api.bhwa233.com` 确认公开原帖，经 [Social Media Downloader](https://github.com/Vette1123/social-media-downloader#api-reference) 获取文件。 | 对分片 MP4 在手机本地重新封装，保留原始音视频码流，核对前后时长。避免系统相册将视频识别为零秒。 |
| Vimeo | 按 [ClipForge 文档](https://github.com/Ankanlearn2003/ClipForge) 对接 `clipforge-production-c07ae792.up.railway.app`。服务会临时处理文件。 | 只处理公开数字链接。用同一原帖构造文件请求，核对视频来源、片名、附件名称、长度及双轨时长。[Vimeo 对下载权限的说明](https://help.vimeo.com/hc/en-us/articles/12426502581265-How-to-download-a-video-on-Vimeo)适用。 |
| Facebook | 可经 [btch-downloader](https://github.com/hostinger-bot/btch-downloader) 的 `backend1.tioo.eu.org` 查询，下载站点为 `d.rapidcdn.app`。另可选 WebDownloader。 | 核实分享者及作品编号，受限时停止。备用服务需单独点选，不会在后台逐站转发链接。 |
| Pinterest、Instagram | 可选 `downloader-api.bhwa233.com` 或 WebDownloader。 | 将时间单位与实测时长比对。Instagram 未提供有效时长时，还要核对作品编号、缩略图、标题、实际文件长度及双轨时长。 |
| Threads、Twitch 等 | 可从 `downloader-api.bhwa233.com` 读取有明确归属的公开文件。 | 核对原帖链接、平台名、附件来源和内容类型。 |
| 其余平台 | 在设备上运行原有公开页面读取器和媒体组件。不同来源的可用性各异。 | 核查每个作品和实际媒体。只有单一预览、封面、错误网页或截断文件时不能作为正常成片交付。 |

Android 按设备能力读取 AV1 的音视频轨道，实际解码开头、中部和接近末尾的画面，避免仅按文件扩展名判断。Android 支持情况见[官方媒体格式表](https://developer.android.com/media/platform/supported-formats)。

本次主要依据公开接口约定编写本项目自己的安卓适配代码。第三方托管服务的实现、域名和可用性由各自运营方控制，未将别人的服务器源码、账号、私钥或签名材料打进安装包。项目开源许可也不等同于视频内容许可。请遵守各站使用规则，包括 [Social Media Downloader 的服务条款](https://www.socialdownloader.space/terms)。


## 怎麼確認已經下載

確認完成頁顯示「已保存到相册」，再到系統相簿開啟檔案。查看時長，將進度列移至中間和尾端，必要時切換飛航模式重播。只有縮圖、網頁標題、短暫預覽或任務編號，都不足以確認完整影片已儲存。

若想排查錯誤，先記錄平台、App 版本、是否出現確認頁和畫面上的錯誤提示，再到 Issues 留言。請勿在公開討論提供 Cookie、帶簽名的網址、私人作品或訂閱內容。

開發者可在 `android/app/src/main/java/studio/youguang/wenan/` 下查看 PhoneOnline、PhoneVideoJob、PhoneTransfers 等模組，在 `web/platforms.json` 查看網址分類。
