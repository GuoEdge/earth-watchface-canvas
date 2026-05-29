# Earth Live Watch Face — 代码说明文档

## 项目概览

Wear OS 3D 地球表盘。GLES 2.0 渲染地球球体(day/night纹理+实时晨昏线)，Canvas 叠加 UI(时间/日期/农历/弧线/指针)。

**设备:** Samsung Galaxy Watch 4 (SM-R8950, Mali-G68 GPU, API 36)
**模拟器:** Wear_OS_Large_Round (API 33, Swiftshader — 不可靠)
**GL_SCALE:** 1.00f → pbuffer 450×450 (省 GPU/带宽)

---

## 架构与数据流

```
                         EarthWatchFaceService
                                │
                    ┌───────────┼───────────┐
                    │           │           │
              ConfigActivity  TapListener  ComplicationSlots
                    │           │
            SharedPreferences   │
                    │           │
                    ▼           ▼
              EarthRenderer (CanvasRenderer2)
                    │
            ┌───────┼────────┐
            │       │        │
       EarthGles  SunCalc  LunarCalendar
       (EGL/GLES) (太阳)    (农历)
            │
      glReadPixels → Bitmap → Canvas.drawBitmap
```

## 核心渲染管线

```
1. SunCalculator.sunDirection(UTC) → FloatArray(3) 太阳方向
2. EarthGles.init(sz, dayTex, nightTex)
   ├─ EGL14 创建 pbuffer surface
   ├─ mkShaders() 编译 GLSL 顶点/片段着色器
   ├─ mkSphere() 生成 80×192 球体网格(VBO+IBO)
   └─ mkTex() 上传 day/night 纹理(GLES 2.0)
3. EarthGles.render(sz, ry, sunDir)
   ├─ eglMakeCurrent(pbuffer)
   ├─ 设置 MVP 矩阵(透视26°+view+model旋转ry)
   ├─ 上传 sunDir uniform + 绑定纹理
   └─ glDrawElements 渲染球体
4. EarthGles.capture(sz) → glReadPixels → IntArray → Bitmap(翻转Y)
5. Canvas.drawBitmap(earthBmp) + drawClouds + drawArcs + drawHands + drawTime + drawDate
```

## 模块功能说明

### 1. SunCalculator.kt — 太阳方向计算
**职责:** 根据 UTC 时间计算真实太阳在空间中的方向向量。
**算法:**
- `ha = -(UTC_hour/12) × π` — 小时角(正午=0, 午夜=-π)
- `dec = -23.44° × cos(2π/365×(doy+10))` — 太阳赤纬(黄赤交角)
- `sunDir = normalize(cos(dec)×cos(ha), sin(dec), cos(dec)×sin(ha))`
**重要:** ha 已经包含真实地球自转(15°/h)。sunDir 在物理世界空间中变化极慢(~0.004°/s)。

### 2. EarthGlesRenderer.kt — GLES 地球渲染
**职责:** 用 OpenGL ES 2.0 渲染带昼夜纹理的 3D 地球球体。
**核心要素:**
- **EGL 上下文:** pbuffer surface(离屏渲染, 不依赖 SurfaceView)
- **球体网格:** 80纬度×192经度, UV 映射 equirectangular
- **片段着色器(当前版本):**
  - `NdotL = dot(normal, sunDir)` — 面法线与太阳夹角
  - `t = smoothstep(-0.18, 0.10, NdotL)` — 柔和晨昏线(宽度0.28, 向暗面偏移模拟大气散射)
  - `dayLit = dayColor × (0.85 + t×0.15)` — 亮面85%最低亮度
  - `bc = mix(nightColor, dayLit, t)` — 混合 day/night 纹理
  - `specular = pow(reflect, 30) × 0.65 × t` — 海洋反光(仅亮面)
- **MSAA 4×:** 抗锯齿(回退到无AA)
- **capture():** glReadPixels GL_RGBA → IntBuffer → Bitmap(Matrix翻转Y轴)

### 3. EarthRenderer.kt — Canvas 渲染器
**职责:** 用 Android Canvas API 将 GLES 地球 + UI 元素绘制到表盘 Surface。
**关键设计决策:**
- **CanvasType.SOFTWARE** — 软件渲染(与 GLES 兼容, 硬件 Canvas 与 glReadPixels 不兼容)
- **GL_SCALE = 1.00f** — pbuffer 450²(与屏幕同尺寸, 权衡画质和性能)
- **动画模式:**
  - Mode 0(点击动画): 点击→720° spin(1.5s ease-out), 无慢转。三星手表性能安全。
  - Mode 1(慢速旋转): 4°/s 持续慢转。点击无反应。每帧重绘。
- **纹理管理:** 懒加载 + ensureTextures(), 资源回收在 onDestroy()
- **调色板系统:** 5套主题色(默认/冰蓝/纯白/烈焰/森绿)
- **弧形数据槽:** 4个弧形(电量/天气/UV/降水概率等), 与 Complication 互斥
- **云层:** Cloud纹理叠加(alpha=150) + 暗面渐变遮罩(0x60黑, 60%过渡点)
- **大气辉光:** 预渲染 RadialGradient bitmap 缓存

### 4. EarthWatchFaceService.kt — 表盘服务入口
**职责:** Wear OS WatchFaceService 实现, 注册设置选项和 Complication 槽位。
**设置(Schema 内, 三星限制最多8项):**
- 主题色(5选项)
- 显示农历(开/关)
- 显示传感器(开/关)
- 弧线数据×4(6选项+关闭)
- 字体样式(4选项)
**Schema 外(仅 ConfigActivity):**
- 动画模式: 点击动画(0) vs 慢速旋转(1)
- 云层效果(开/关)

### 5. EarthConfigActivity.kt — 设置界面
**职责:** 手机/手表上的表盘配置 Activity。
**实现:** 遍历所有 UserStyleSetting, 每项显示标签+切换按钮, 写入 SharedPreferences。

### 6. 其他文件
- **LunarCalendar.kt:** 农历转换(公历→农历+干支)
- **WeatherFetcher.kt:** 天气数据获取
- **NotificationCountProvider.kt:** 通知计数
- **EarthCanvasComplication.kt:** Complication 绘制适配器
- **InstanceRemovedReceiver.kt:** 表盘实例删除广播接收器

## 晨昏线运作原理

```
真实物理:
  UTC → SunCalculator.sunDirection() → 太阳在空间中的方向(世界坐标,变化极慢)
  
模型渲染:
  ry = 地球Y轴旋转角(慢转模式: CHINA_RY + time×4°/s)
  模型矩阵旋转 = rotateY(ry) × rotateX(-8°) × scale(1.1)
  vNormal(世界空间) = modelMatrix × aNormal(顶点局部法线)
  
片段着色器:
  NdotL = dot(vNormal, sunDir)  // 表面法线与太阳夹角
  t = smoothstep(-0.18, 0.10, NdotL)  // 软晨昏线
  像素 = mix(夜景纹理, 日景纹理×亮度, t) + 高光
  
关键: sunDir在世界空间近固定, 地球旋转使vNormal变化,
      晨昏线在屏幕上以地球自转速度(4°/s)扫过可见面。
      每帧重绘 → 实时位置 → 自然真实。
```

## 关键经验教训

1. **glReadPixels 是硬件墙** — Mali-G68 DMA 限制同步 GPU→CPU 传输 ~53ms(GLES_1.50)/~24ms(GLES_1.00)
2. **HARDWARE Canvas + glReadPixels = 地球黑色** — Samsung 上 CPU Bitmap→GPU 纹理上传静默失败
3. **ImageReader + EGL window surface** — Samsung 驱动不同步 BufferQueue
4. **PBO 异步回读** — 80% 命中率但颜色通道映射不可靠, 已废弃
5. **帧跳跃不适用于 GLES 内容** — 旋转编码在渲染输出中, 跳帧=显示陈旧bitmap
6. **模拟器不代表真实设备** — Swiftshader 伪造GPU, glReadPixels 仅 ~16ms 内存拷贝
7. **Canvas.drawBitmap vs Bitmap.createBitmap** — Matrix 用法不同: Canvas 源→目标, createBitmap 目标→源
8. **不要重复计算时间** — SunCalculator 已含地球自转(ha), 额外旋转会导致双重计算
9. **坐标对齐复杂** — SunCalculator 物理坐标 vs GLES 模型坐标对齐需验证
