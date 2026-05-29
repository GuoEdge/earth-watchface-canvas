# Earth Live Watch Face - Wear OS

## 构建说明

### 前提条件
- Android Studio Hedgehog (2023.1.1) 或更高版本
- JDK 17
- Android SDK 34 (Wear OS 5 / One UI Watch 8.0)

### 构建步骤

1. 用 Android Studio 打开 `wearos/` 目录
2. 等待 Gradle 同步完成
3. 连接 Wear OS 设备或启动模拟器
4. 点击 Run 部署到手表

### 命令行构建 (需要安装 Gradle 8.5)
```bash
cd wearos
gradle wrapper --gradle-version 8.5
./gradlew :wear:assembleDebug
```

## 项目结构

```
wearos/
├── build.gradle.kts          # 根构建文件
├── settings.gradle.kts       # 项目设置
├── gradle.properties          # Gradle 属性
├── gradle/wrapper/
│   └── gradle-wrapper.properties
└── wear/
    ├── build.gradle.kts       # Wear 模块构建 (minSdk=30, targetSdk=34)
    └── src/main/
        ├── AndroidManifest.xml
        ├── assets/textures/    # 卫星纹理 (earth_day.jpg, earth_night.png, earth_cloud.png)
        ├── res/
        │   ├── drawable/preview_earth.xml
        │   ├── values/strings.xml
        │   └── xml/watch_face.xml
        └── java/com/earthwatch/face/
            ├── EarthWatchFaceService.kt   # 表盘服务入口
            ├── EarthRenderer.kt            # 主渲染器(3D+2D合成)
            ├── EarthGlesRenderer.kt        # OpenGL ES 2.0 地球渲染
            ├── SunCalculator.kt            # 太阳位置/晨昏计算
            └── LunarCalendar.kt            # 农历/干支纪年

## 兼容性

| 平台 | 版本 |
|------|------|
| Wear OS | 3.0+ (API 30+) |
| One UI Watch | 5.0 / 8.0 (Samsung) |
| 编译SDK | 34 (Android 14) |

## 功能特性

- 3D 地球实时渲染 (OpenGL ES 2.0)
- 晨昏线根据北京时间动态变化
- 东亚中国区域锁定
- 大气散射辉光效果
- 农历 + 干支纪年显示
- 电池/压力/心率弧形指示器
- 点击唤醒动画
- 环境模式支持

## 纹理

卫星纹理位于 `assets/textures/`:
- earth_day.jpg (NASA Blue Marble)
- earth_night.png (城市灯光)
- earth_cloud.png (云层)

如果纹理加载失败，自动使用高质量程序化纹理。
