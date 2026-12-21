# iFAFU

**福建农林大学的课表、考试与日程，一页安排清楚。**

采用 Material 3 界面，支持课程查询、个人日程、桌面小组件和本地提醒。

<p align="center">
  <a href="https://github.com/Doublesail-A/iFAFU/releases/latest"><strong>下载最新版 · 1.2.3</strong></a>
  &nbsp;·&nbsp;
  <a href="docs/RELEASE-1.2.3.md">查看更新</a>
  &nbsp;·&nbsp;
  <a href="docs/PROGRESS.md">了解课表与校历</a>
</p>

## 界面预览

<p align="center">
  <img src="images/readme/home.jpg" width="31%" alt="iFAFU 今日安排主页" />
  <img src="images/readme/timetable-light.jpg" width="31%" alt="浅色课表" />
  <img src="images/readme/timetable-dark.jpg" width="31%" alt="深色课表" />
</p>

<p align="center"><sub>今日课程与考试 · 周课表 · 浅色和深色模式</sub></p>

## 日程与小组件

<p align="center">
  <img src="images/readme/agenda-editor.jpg" width="29%" alt="添加日程" />
  <img src="images/readme/agenda-overlap.jpg" width="29%" alt="日程与课程重叠显示" />
  <img src="images/readme/widget.jpg" width="39%" alt="显示课程和考试的小组件" />
</p>

<p align="center"><sub>创建个人日程 · 与课程错开显示 · 桌面查看课程和考试</sub></p>

## 功能

- 查看课程表、成绩、选修和考试安排，主页突出显示今天接下来的事项。
- 首次登录后按上课地点识别仓山或大学城校区。可在「软件设置」或「课表设置」手动切换。
- 添加带日期、时间、地点、备注和颜色的个人日程，可与课程同时显示。
- 桌面小组件支持 1×4、2×4、2×2 三种尺寸。当天结束后自动显示下一个有安排的日期。
- 从侧栏「日程与课程备份」导出个人日程和手动课程，支持本机文件与 WebDAV 恢复。
- 设置课程与日程提醒、考试提醒，并将课表导入手机日历。
- 简易评教按课程类型提出五个问题，支持 A～D 预览。也可以逐项手动评分或一键提交。
- 从「软件设置」选择 9 种固定配色，或跟随下一节课、课表背景、系统壁纸。应用和小组件同步换色。
- 按学期读取学校校历，处理放假和调课安排。校历数据与处理说明见[课表编排文档](docs/PROGRESS.md)。

## 安装

从 [GitHub Releases](https://github.com/Doublesail-A/iFAFU/releases/latest) 下载 APK 安装。选择 `debug` 包可与原版 iFAFU 并存。首次使用提醒功能时，请按系统提示开启通知和闹钟权限。

更新时请直接覆盖安装相同类型的 APK，保留本机数据。桌面小组件默认启用常驻刷新，可在「提醒与日历导入」中关闭。

手机日历导入会在设备上创建本地日历，是否同步到云端由日历应用设置决定。

## 开发

需要 JDK 17 和 Android SDK。构建调试版：

```sh
./gradlew :app:assembleDebug
```

感谢 [woolsen/iFAFU](https://github.com/woolsen/iFAFU) 原作者及所有开源依赖的贡献者。第三方许可见 [docs/THIRD_PARTY.md](docs/THIRD_PARTY.md)。

