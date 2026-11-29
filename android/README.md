# Android TV 壳

三个变体，各是一个 Activity 的 WebView 壳，把网页播放器放进电视的桌面里，可以同时安装：

| 变体 | 包名 | 页面 | APK |
| --- | --- | --- | --- |
| 完整版 | `io.github.andrewgoal.m3uplayer` | `/?tv=1` | `m3u-player-tv.apk` |
| 简洁版（桌面名：气象分析，第一个源） | `io.github.andrewgoal.m3uplayer.simple` | `/simple.html?tv=1` | `m3u-player-tv-simple.apk` |
| 看电视（桌面名：看电视，最后一个源） | `io.github.andrewgoal.m3uplayer.tv` | `/simple.html?tv=1&src=last` | `m3u-player-tv-last.apk` |

「看电视」和简洁版是同一套实现，只多一个 `src=last` 参数。之所以单独打包：这台盒子的桌面
（`com.hisight.mslauncher`）每个包只显示一个图标，同一个 APK 里放两个 LAUNCHER Activity
会互相顶掉，所以用两个包名来做两个桌面入口。

两个都只做播放之外的事情（全屏、常亮、自动播放、按键转发），共用 `ShellActivity`；按键语义在 `MainActivity` / `simple/src/.../SimpleActivity.java` 里各写各的。它不做播放：

- 页面来自 `https://andrewgoal.github.io/m3u-player/?tv=1`，改前端不用重装 APK
- 全屏、常亮、无标题栏，遥控器返回键先交给网页（收控制条 / 退影院模式），网页不要了才退出
- 允许无手势自动播放（电视上没法先点一下）
- 遥控器播放/暂停/快进/上一台/下一台转发给网页
- HTML5 视频全屏交给 `WebChromeClient` 渲染
- 简洁版的画面/声音走 **ExoPlayer（Media3）**：SurfaceView 硬解，TS 分片和 fMP4 的 HLS 都吃；网页那层 `<video>` 和 hls.js 已经删掉，播不了只提示换台
- 简洁版返回键做了连按两次退出（防误触）

## 依赖

- JDK 17（build-tools 34 的 d8 在 JDK 21+ 会崩，脚本会自动切到 17）
- Android SDK：`build-tools;34.0.0` + `platforms;android-34`
- 简洁版会用到 ExoPlayer：`./fetch-deps.sh` 自动把 14 个 jar 抓到 `vendor/`（约 14MB，不进仓库），`build.sh` 首次构建会自动调用

```bash
sdkmanager "build-tools;34.0.0" "platforms;android-34"
```

## 构建 / 安装

```bash
./build.sh                       # 完整版：android/m3u-player-tv.apk
./build.sh --simple              # 简洁版：android/m3u-player-tv-simple.apk
./build.sh --tv                  # 看电视：android/m3u-player-tv-last.apk
./build.sh --install             # 构建并 adb install -r
./build.sh --simple --launch     # 构建、安装、启动简洁版
SERIAL=192.168.1.10:5555 ./build.sh --launch   # 指定设备
```

没有 Gradle：`aapt2` 编译资源 → `javac` 编译 → `d8` 转 dex → `zipalign` → `apksigner`。全流程几秒钟，只依赖 SDK 自带的工具。

首次构建会在 `~/.config/m3u-player-tv/tv.jks` 生成签名密钥（密码 `m3u-player-tv`）。想用自己的密钥：

```bash
KEYSTORE=/path/to/my.jks STOREPASS=xxxx ./build.sh
```

## 换地址

默认地址写在 `MainActivity.DEFAULT_URL`，也可以在运行时用 intent extra 覆盖（调试本地页面很方便）：

```bash
adb shell am start -n io.github.andrewgoal.m3uplayer/.MainActivity \
  -e url "http://192.168.1.2:8080/?tv=1"

adb shell am start -n io.github.andrewgoal.m3uplayer.simple/.SimpleActivity \
  -e url "http://192.168.1.2:8080/simple.html"
```

`--launch` 时也可以用环境变量临时指定（不改 APK 里的默认值）：

```bash
TV_URL="http://192.168.1.2:8080/?tv=1" ./build.sh --launch
```

要改 APK 的默认地址，编辑 `MainActivity.DEFAULT_URL` 后重新构建。

## 调试

壳打开了 WebView 调试（`setWebContentsDebuggingEnabled(true)`），电脑上：

```bash
adb forward tcp:9222 localabstract:webview_devtools_remote_$(adb shell pidof io.github.andrewgoal.m3uplayer)
# Chrome 打开 chrome://inspect
```

页面里的 `console.log` 也会进 logcat：

```bash
adb logcat | grep M3UPlayerTV
```

## 说明

- 简洁页的 `simple.css` / `simple.js` 在 `simple.html` 里带了 `?v=` 版本号：改完前端记得把版本号加一，否则盒子上的 WebView 会继续用 HTTP 缓存里的旧文件
- 包里没有打包网页资源，断网时靠页面自己的 Service Worker 缓存兜底；要完全离线可以把 `../index.html`、`../player`、`../icons` 复制进 `assets/` 并改成 `file:///android_asset/index.html`，但那样每次改前端都要重装。
- `usesCleartextTraffic="true"`：部分老 IPTV 源还是 `http://`。
- 签名密钥不进仓库。换机器构建时把 `tv.jks` 一起带过去，否则只能卸载重装。

## 排查播放问题

简洁版 / 看电视的原生播放器会把状态写进应用私有目录的 `player.log`（每次最多 512KB，
按行追加并立即落盘）：换台、缓冲、解码器名、视频编码与分辨率、加载错误、播放结束。
盒子死机或重启后 logcat 已经没了，这个文件还能看到最后发生了什么：

```bash
adb root   # 盒子 adbd 可 root 时
adb shell cat /data/data/io.github.andrewgoal.m3uplayer.tv/files/player.log
adb shell cat /data/data/io.github.andrewgoal.m3uplayer.simple/files/player.log
```

另外，源站偶尔会返回“假的点播列表”（带 `#EXT-X-ENDLIST`、分片是 `.svg`/`.webp`），
播放器会重连一次，仍不行就停在失败页提示换台，不会自动跳到下一台。
