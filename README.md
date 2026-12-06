# 海上船舶

把家里闲置的旧安卓手机插上电，变成一块常亮的观察屏，看附近港口的船舶进出。

这是一款个人、非商业用途的安卓应用（`com.stmac.seaships`，版本 1.2）。画面只围着你自己保存的位置转，不预设任何城市，也没有写死的港口名单。在保存位置之前，不会去拉取港口或船舶。

最低系统是 Android 7（minSdk 24）。竖屏和横屏都有布局（`screenOrientation="fullUser"`，另有 `layout-land`）。界面沉浸显示。插上电源时屏幕保持常亮，拔掉电源后不再强制常亮。

## 设定位置

右上角是「设定位置」。

1. 使用当前位置（会请求定位权限）。
2. 用 Nominatim 搜索城市或地点。两次查询至少间隔 1.1 秒，并注明 © OpenStreetMap contributors。
3. 直接输入十进制纬度和经度。

拒绝定位权限不影响搜索和手输坐标。换了位置之后，坐标、地图和数据请求都会改到新的中心。

## 附近港口

港口按这一次设定的位置现查，不使用深圳或珠江口之类的固定名单。先在 50 海里（92.6 公里）里找主要港口；主要港口少于两座时扩到 170 公里，最多再扩到 250 公里。

港口来自两处，都按距离筛选：

- OpenStreetMap Overpass 的港口 / 港湾要素，在手机上大约缓存一天。
- 随应用打包的 Natural Earth 世界港口名录（公有领域，见 `sea-ships/src/main/assets/world-ports.json`）。地图服务暂时连不上时，主要港口仍然能对上。

进港、出港、停泊、锚泊、在航，是对照这一次找到的港口，用航行状态、航速、航向和目的地文字判断的。船标：方型货船（油轮也算）、宽体客船、尖头高速船、圆点其他。颜色：绿进、蓝出、白泊、琥珀锚、橙在航。

## 船舶数据

船舶来自 Open Waters AIS。50 海里内用最近点查询；范围被扩大时改用包围盒查询，并在画面上说明结果可能被截断。屏幕上会显示接口返回的署名。

## 地图

地图是当前位置周围的一小片 OpenStreetMap 瓦片，加上深绿色的军事风格着色，大约缓存一周。画面上注明「地图 © OpenStreetMap contributors」。

## 不要拿来导航

本应用只供个人看看热闹，不是航海导航或航行安全工具。船位、航速和港口都可能延迟、缺漏或不准，不能用来决定怎么开、怎么靠港。

## 署名

- 船舶：Open Waters AIS（https://openwaters.io/ais/）
- 地图与地名：© OpenStreetMap contributors（瓦片与 Nominatim）
- 主要港口名录：Natural Earth，公有领域

## 安装已发布的 APK

[Release](https://github.com/Stephenyan2022/su-sea-ships/releases) 里的安装包是调试签名，文件名为 `sea-ships-1.2.apk`。如果手机上已经装过签名不同的同包名应用，需要先卸载再装。

## 自己编译

需要 Android SDK 35 和 JDK 17。在本机 `local.properties` 里写上 `sdk.dir`，然后：

```
./gradlew :sea-ships:assembleDebug :sea-ships:testDebugUnitTest
```

单元测试会用打包的 Natural Earth 港口名录核对东京（约 50 海里内的东京、横滨）和上海（无 Overpass 结果时扩到 170 公里，含宁波、舟山）。调试包会用 Android 调试证书签名。仓库里没有密钥库，也没有签名口令。

## 许可

源代码使用 MIT 许可证，见 `LICENSE`。数据仍遵守各自提供方的条款，不因这份源代码许可而改变。

相关项目：[飞机雷达](https://github.com/Stephenyan2022/su-plane-radar)
