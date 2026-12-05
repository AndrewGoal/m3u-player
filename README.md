# 海纳百川-播放器

海纳百川-播放器 是一个零依赖、无广告、可嵌入的网页播放器：读 M3U/M3U8 文本，支持普通视频与 HLS 直播，支持静态文件、跨域 URL 和浏览器端 Provider 实时生成播放列表。

在线地址：<https://andrewgoal.github.io/m3u-player/>

本仓库只有纯网页 / PWA 版本；Android TV 原生播放器（ExoPlayer、两个桌面入口、启动台、节目源管理）已拆分到独立仓库 [m3u-tv](https://github.com/AndrewGoal/m3u-tv)。

## 调用方式

最简单：

```html
<iframe
  src="https://andrewgoal.github.io/m3u-player/?embed=1&m3u=https%3A%2F%2Fexample.com%2Flist.m3u"
  title="播放列表"
  allow="autoplay; fullscreen; picture-in-picture"
  allowfullscreen></iframe>
```

进阶方式（Provider + 静态兜底）见 [`docs/API.md`](docs/API.md)。

## 两个示例

- [气象万千](https://andrewgoal.github.io/m3u-player/examples/weather.html)：Provider 在浏览器里实时抓取天气网/齐鲁网数据生成 M3U，失败回退到[静态M3U文件（由气象万千项目每半小时生成一次）](https://andrewgoal.github.io/cctv_weather_forecasting_m3u/cctv_weather_forecasting.m3u)。
- [气象万千-直接加载以上M3U文件](https://andrewgoal.github.io/m3u-player/?m3u=https://andrewgoal.github.io/cctv_weather_forecasting_m3u/cctv_weather_forecasting.m3u)：https://andrewgoal.github.io/m3u-player/?m3u=https://andrewgoal.github.io/cctv_weather_forecasting_m3u/cctv_weather_forecasting.m3u
- [IPTV 试播](https://andrewgoal.github.io/m3u-player/examples/iptv.html)：直接用 `?m3u=` 加载 `iptv.yang-1989.xyz/playlist.m3u`，来源：https://yang-1989.eu.org/

## 特性

- 节目源区域：内置气象分析（无滞后，现取）/ 气象分析（或滞后，兜底）/ 电视节目（国内外电视台）三个不可删除的源，支持添加、删除、点击切换；`?sources=0` 可隐藏
- 解析 `#EXTINF`、`group-title`、`#EXTGRP`，按栏目筛选、搜索、自动连播
- hls.js + 原生 HLS 回退
- 自动升级 `http://` 播放地址到 `https://`
- 播放列表本地缓存，断网时可回退
- 可安装的 PWA：离线打开应用外壳、桌面图标、独立窗口，新版本就绪时提示刷新
- 定时检查更新，刷新列表不打断当前播放
- iframe 通信：`m3u-player:ready` / `change` / `playing` / `error`，以及 `refresh` / `play` 指令
- 配置化标题、时区、存储命名空间和数据源顺序

## 电视浏览器 / 遥控器

网页本身会识别 Android TV 之类的电视浏览器（也可以手动加 `?tv=1`），切换成 10 英尺界面：字号放大、列表在右、焦点框加粗，并接管遥控器按键。这只是 Web 端的遥控器适配，仍然运行在浏览器 / PWA 里。

| 按键 | 作用 |
| --- | --- |
| 方向键 | 在按钮 / 栏目 / 节目之间移动（几何空间导航，节目单里按左键回播放器） |
| OK / 确认 | 播放选中的节目、按下当前焦点按钮 |
| 播放 / 暂停 | 播放或暂停 |
| 上一台 / 下一台 | 切换节目（等价于媒体键上一曲 / 下一曲） |
| 快进 / 快退 | 点播快进 30 秒、快退 10 秒；直播则切台 |
| 返回 | 退出影院模式 → 收起控制条 / 菜单 → 交给浏览器返回 |

视频区自绘了控制条（上一台 / 播放暂停 / 下一台 / 进度 / 音量 / 影院模式），因为原生 `<video controls>` 不认遥控器。

Android TV 上的原生播放器（ExoPlayer 硬解、两个桌面入口、启动台、节目源管理）在另一个仓库：[m3u-tv](https://github.com/AndrewGoal/m3u-tv)。本仓库不再包含 Android 壳、APK 或 `simple.html`。

## 开发

```bash
npm test
```

静态文件由 GitHub Actions 部署到 GitHub Pages；播放器没有构建步骤。

## License

GPL-3.0
