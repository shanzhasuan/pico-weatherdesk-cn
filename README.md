# 空间天气台

面向 PICO 的中文空间天气应用。天气台与周围环境同时显示，按所选城市的天气呈现晴天日光、流动云层或雨幕和雨声。

支持北京、上海、深圳常用城市入口，以及国内城市和区县搜索。页面展示温度、体感、湿度、风速和五日预报；预报可以直接跳转查看，字号较大，面板保持水平。天气请求失败时保留城市缓存和原数据时间。

天气数据来自 Open-Meteo 模型预报，无需用户 API Key，不申请设备定位。行政与坐标数据的来源及许可证见 `third-party/administrative-data/`。草地环境与太阳表面素材由 PICO AI Generation Service 生成；雨声为本项目生成的循环音频。

## 构建

需要 JDK 17、Android SDK 35。项目采用 Gradle 8.13、AGP 8.13.2、Kotlin 2.1.20 和 PICO Spatial SDK 6.3.4，依赖从公开仓库下载。

```bash
./gradlew assembleRelease
```

发布构建交由平台签名。独立本地测试可使用默认 Android 调试签名：

```bash
./gradlew assembleDebug
```

包名为 `com.spatialweather.weatherdesk`，首次 VibeLab 发布版本为 `V1.0.0`。运行时使用 `app/src/main/assets/` 中预先打包的资源，Gradle 构建不依赖 Spatial Editor 或 Node。

主界面位于 `app/src/main/java/com/spatialweather/weatherdesk/content/`，天气与城市搜索逻辑位于同包下的 `weather/`。所有开发日志、本机配置和发布上传图片保留在本地，不属于构建源码。
