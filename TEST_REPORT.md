# Ty 10.11.0-debug 源码构建记录（完整功能验证截至 10.9.2）

文档更新日期：2026-08-22

## 1. 构建环境

- Android Studio JBR 21.0.5
- Gradle 8.5 / Android Gradle Plugin 8.2.0
- compileSdk / targetSdk 35，minSdk 29
- CameraX 1.4.2
- AndroidX Media3 1.9.4
- ML Kit Barcode 17.3.0 / 中文 OCR 16.0.1 / Object Detection 17.0.2 / Image Labeling 17.0.9 / ZXing Core 3.5.4
- 当前构建 APK：`deliverables\Ty-10.11.0-debug.apk`，137,044,915 字节

## 2. 构建与静态检查

| 检查项 | 结果 |
|---|---|
| 当前源码版本 | 通过：versionCode 36 / versionName 10.11.0 |
| APK 包名 | 通过：`com.percy.typhoto` |
| SDK | 通过：min 29 / target 35 / compile 35 |
| `:app:compileDebugJavaWithJavac` | 通过 |
| `:app:assembleDebug` | 通过 |
| `:app:lintDebug` | 通过：0 Fatal、0 Error、169 个非阻断警告；剩余主要为既有竖屏锁定、API、依赖和可访问性提示 |
| `:app:testDebugUnitTest` | 正常完成；项目无单元测试源码，结果为 `NO-SOURCE` |
| ZIP 对齐 | 通过：`zipalign -c -v 4` |
| APK 签名 | 通过：APK Signature Scheme v2，Android Debug 证书，1 个签名者 |
| 最终 APK SHA-256 | `D176990128E270808EA7EEC00D67FDFC367406215C299DE5A3CBE86FC83DCF02` |

5.0.0–10.5.0 章节保留历史回归证据；第 22–27 节记录 10.6.0 相机控制、10.7.0 倒记提醒、10.8.0 录屏截图基线、10.9.0 历史捕获区方案、10.9.1 完整画面修复以及 10.9.2 控制栏常驻和播放声音验证。10.10.0 已完成本节所列源码构建、Lint 和测试任务；10.9.3–10.10.0 的新增交互尚未形成独立真机验收章节，不将其表述为已完成 Redmi Turbo 4 Pro 真机验收。

## 3. 模拟器与界面适配

测试设备：Android 16 / API 36 模拟器。

| 显示条件 | 验证结果 |
|---|---|
| `1080 × 2400`、420 dpi | 首页搜索框、拍摄中心/文件记录双入口、可横向滑动的底部功能区、文件记录搜索与 3×4 功能区完整；拍摄中转页、独立媒体页和扩展页均不出现 |
| `1280 × 2772`、480 dpi | 既有历史适配基线通过；6.0.0 新布局尚待 Redmi Turbo 4 Pro 真机复核 |
| 相机 1280 尺寸模拟 | 预览 `[0,72][1280,1386]`，控制区 `[0,1386][1280,2700]`，安全区域上下各 1314 px |

`1280 × 2772` 为模拟器尺寸覆盖，不等同于 Redmi Turbo 4 Pro / HyperOS 真机验收。

## 4. 5.2.2 首页便捷区域历史基线

| 验证项 | 结果 |
|---|---|
| 首页功能弹窗 | “拍摄中心”“文件记录”“扩展功能”点击后显示“打开功能”和“添加到底部便捷区域”；“拍摄中心”的“打开功能”在5.2.2中直接进入相机 |
| 首页原入口保留 | 便捷入口为独立视图副本；添加、弹窗移除和拖放移除均不删除首页原功能卡片 |
| 快捷打开 | 图标和文字点击均执行对应顶层功能默认动作；“拍摄中心”快捷入口直接进入相机；图标按住 800 ms 后松开仍按点击处理 |
| 1 秒拖放 | 图标静止按住约 1.15 秒后开始系统拖放；拖到主页面松开，便捷入口从 3 个减为 2 个，首页原功能卡片仍位于原网格位置 |
| 跨页面拖放 | 从扩展页便捷区发起拖动时自动切回首页并正常接收放置 |
| 无效放置 | 拖到固定标签等无效区域后入口数量不变 |
| 便捷区禁用改名 | 便捷文字按住 1.5 秒未出现改名弹窗，松开后仍按普通点击打开；图标长按只进入拖放，不进入改名 |
| 主页面改名保留 | 首页原功能项仍按住 2 秒改名；便捷入口只同步显示主页面名称，不提供独立名称编辑 |
| 持久化 | 强制停止并重启后，便捷入口选择和添加顺序保持；未知或重复功能 ID 仍会被清理 |
| 后续扩展 | 使用稳定字符串 ID、图标资源、默认动作和有序首选项列表；重复与未知 ID 在加载时清理 |
| 布局与触摸目标 | 便捷区域 `80dp`，横向入口 `124×56dp`；图标 `48×48dp`、文字区 `76×56dp`，第四项起横向滚动 |
| 1080×2400 / 420 dpi | 单入口、三入口、弹窗和拖放后的两入口均完整，无裁切 |
| 1280×2772 / 480 dpi | 当前两个便捷入口与首页、拍摄、扩展固定标签完整显示，无越界 |

代表性运行证据：

```text
validation/home_quick_initial.png
validation/capture_popup.png
validation/after_add_capture.png
validation/three_shortcuts.png
validation/after_drag.png
validation/preview_home_5.2.1.png
validation/window_quick_label_no_rename.xml
validation/window_quick_icon_under_1s.xml
validation/window_quick_icon_1s_drag.xml
validation/home_5.2.1_redmi.png
validation/window_5.2.1_redmi_home.xml
validation/window_5.2.2_home.xml
validation/window_5.2.2_capture_popup.xml
validation/window_5.2.2_capture_center_direct_camera.xml
validation/window_5.2.2_capture_return_home.xml
validation/window_final_5.2.2_home.xml
validation/window_final_5.2.2_capture_popup.xml
validation/window_final_5.2.2_capture_center_direct_camera.xml
validation/window_final_5.2.2_capture_return_home.xml
```

## 5. 5.1.3 文件记录模块实现与覆盖

本节状态综合当前源代码检查与第 5 节的最终 APK 运行证据。未覆盖的样本类型会单独标明，不能把轻量编辑能力等同于完整 Office/PDF 编辑器。

| 需求 | 当前静态证据 | 状态 |
|---|---|---|
| 首页文件记录入口 | 首页网格包含带独立图标的“文件记录”；点击启动 `FileRecordActivity` | 最终 APK 运行通过 |
| 首页搜索直达 | 为文字、语音、视频的新建与导入注册搜索目标，并通过启动动作进入对应流程 | `newaudio` 唯一匹配并直达新建语音页；其他目标静态确认 |
| 分类区与内容区 | 分类卡片改为内容自适应高度；格式筛选行、四个格式按钮、类别标签行和动态类别按钮均由 36dp 调整为 24dp；标题16sp、提示11sp、筛选项12sp不变 | 1080×2400实测63px、1280×2772实测72px，均等于24dp；文字完整且无多余底部空白 |
| 滚动记录卡片半高布局 | 卡片固定为102dp；上下外边距各3dp、内边距上下6dp；名称14sp单行省略，格式/时长/类别/修改时间10sp，四个操作按钮30dp高、11sp | 1080×2400实测完整卡片268px，原布局约533–537px；1280×2772实测完整卡片306px；文档、Excel、语音、视频均无文字重叠 |
| 类别标签 | 支持新增、未分类/全部类别筛选、自定义类别 2 秒按住改名及记录分类 | 新增类别及跨安装更新持久化通过；改名逻辑静态确认 |
| 最新排序 | 数据库查询和列表适配器均按 `modified_at DESC, id DESC` 防御性排序 | 新建、导入和编辑保存后置顶通过 |
| Word / Excel / PDF 新建 | 可选择 DOCX、XLSX、PDF，输入名称后生成对应真实格式文件；Excel 显示带行列标题的单元格网格 | Excel 单元格输入、保存重开通过；5.0.0 的三格式新建结果作为其余格式基线 |
| Word / Excel / PDF 导入 | 系统文件选择器限制为 DOCX、XLSX、PDF；5.1.0 新导入 PDF 标记为只读 | 导入 PDF 原页渲染通过，编辑和保存入口已隐藏；复杂 DOCX/XLSX 与损坏样本未测 |
| 文档编辑、预览、保存、导出 | DOCX 和新建 PDF 提供轻量编辑；Excel 每格独立编辑并使用原子草稿；导入 PDF 仅预览、改名、分类和导出 | Excel 两格输入、保存重开、强杀后草稿恢复通过；导入 PDF 只读通过 |
| 语音新建 | `VoiceRecorderActivity` 使用麦克风录制 AAC 音频并保存为 M4A 记录 | 模拟器录制 3 秒并入库通过；真机音质未测 |
| 语音导入与编辑 | 支持音频导入、播放预览、起止毫秒裁剪、AAC/M4A 保存、重命名、分类和导出 | OGG 导入通过；3.072 秒 M4A 裁剪为 2.002 秒并回写通过 |
| 视频新建 | 从文件记录页调用相机录像，成功后把结果导入视频记录 | 模拟器相机录制约 15 秒并回传入库通过 |
| 视频导入与编辑 | 支持视频导入，打开后复用视频标注编辑页；保存结果回写受管副本并更新修改时间 | MP4 导入、打开编辑、保存和修改时间回写通过 |
| 记录名称与操作 | 列表名称支持按住 2 秒重命名；每行有重命名、分类、导出、删除四个等宽按钮 | 四按钮显示及绑定通过；验证记录删除后数据库、文件和恢复目录均清理 |
| 导出面板 | 点击导出弹出保存到本地、蓝牙、微信、企业微信、其他应用和取消 | 面板显示通过；保存到本地成功打开系统文件创建选择器 |

## 6. 5.2.2 最终构建与运行验证

| 验证项 | 最终结果 |
|---|---|
| Debug 构建、Lint、单元测试任务 | 通过；单元测试任务为 `NO-SOURCE` |
| APK 路径、大小、版本、签名和 SHA-256 | `deliverables\Ty-5.2.2-debug.apk`；18,414,240 字节；5.2.2 / code 14；v2 签名通过；哈希见第 2 节 |
| 安装、冷启动及 `AndroidRuntime` 崩溃检查 | `adb install -r` 成功；冷启动成功；最终日志窗口未发现本应用 `FATAL EXCEPTION` |
| `1080 × 2400`、420 dpi 首页与文件记录页 | 通过；首页三卡片、当前便捷区域两个入口和固定三标签完整；文件记录六个入口按三列上下排列，记录卡片含删除按钮 |
| 半高滚动卡片 | 最终5.1.3包在1080×2400 / 420 dpi下四张完整卡片均为268px；滚动后语音、视频卡片均为268px；重命名弹窗和保存到本地/蓝牙/微信/企业微信/其他应用/取消导出面板正常 |
| `1280 × 2772`、480 dpi Redmi Turbo 4 Pro 尺寸模拟 | 通过；首页三卡片、当前两个便捷入口、固定标签和相机上下半屏完整；文件记录24dp筛选行/102dp卡片沿用5.2.0验证基线；检查后已恢复1080×2400 / 420 dpi |
| 记录分类排版与操作 | 两种尺寸下标题、说明、四个格式筛选、全部类别、未分类和自定义类别均完整；“文字记录”“未分类”点击筛选通过，并已恢复全部格式/全部类别 |
| 类别新增、改名、组合筛选和最新排序 | 类别新增/持久化、筛选和最新排序通过；类别改名代码路径确认，最终轮未实际提交新名称 |
| XLSX 单元格编辑与恢复 | A1/B1 分别输入 `Alpha`/`Beta`，保存并重开后均存在；A2 未保存草稿在进程结束后恢复，随后已放弃并清理 |
| 导入 PDF 只读 | 列表显示 `PDF · 只读`；打开后渲染原页，编辑和保存入口不存在 |
| 记录导出与删除 | 六项导出面板和本地系统选择器通过；测试 Excel 经确认删除，数据库、受管文件、恢复目录和草稿目录均无残留 |
| 拍摄入口直达 | 首页“拍摄中心”弹窗“打开功能”和底部“拍摄”均直接进入 `CameraActivity`；Ty 拍摄中转页及媒体工作区中转页均不出现；相机“返回主页面”直接回首页 |
| 文件记录相机回退 | 文件记录“新建视频”进入相机后点击返回，仍回到 `FileRecordActivity`，未被普通拍摄返回首页规则影响 |
| 新建语音录制、音频导入、播放、裁剪、保存、导出 | 新建 M4A、OGG 导入、播放页加载、毫秒裁剪和安全回写通过；导出选择器代码路径确认 |
| 新建视频录像回传、视频导入、编辑、保存、导出 | 新建录像、MP4 导入、编辑保存和记录回写通过；编辑器沿用既有 MediaStore 导出链路 |
| 强制停止并重启后的记录、类别和排序持久化 | 通过；安装更新及多次强制停止后既有记录、类别和最新排序仍存在 |

代表性运行证据保存在：

```text
validation/file-records-large.png
validation/pdf-readonly.png
validation/export-panel.png
validation/excel-grid.png
validation/excel-input.png
validation/excel-reopen.png
validation/excel-draft.png
validation/camera-direct-final.png
validation/record-category-5.1.1-final.png
validation/record-category-5.1.1-redmi.png
validation/record-category-2of3-final.png
validation/record-category-2of3-redmi-final.png
validation/record-card-baseline-5.1.2.png
validation/record-card-half-final.png
validation/record-card-half-redmi-preview.png
validation/home_final_5.2.1_1080.png
validation/home_5.2.1_redmi.png
validation/camera_5.2.1_redmi.png
validation/window_final_delivery_5.2.1_home.xml
validation/window_final_delivery_5.2.1_camera.xml
validation/window_final_delivery_5.2.1_return_home.xml
validation/window_final_delivery_5.2.1_flow_landing.xml
validation/window_final_delivery_5.2.1_flow_gallery.xml
validation/window_final_delivery_5.2.1_flow_camera.xml
validation/window_final_delivery_5.2.1_flow_return_home.xml
validation/window_file_video_return2.xml
validation/window_5.2.2_capture_popup.xml
validation/window_5.2.2_capture_center_direct_camera.xml
validation/window_5.2.2_capture_return_home.xml
```

## 7. 4.1.0 / 4.2.0 媒体功能端到端基线

| 功能 | 操作与证据 | 结果 |
|---|---|---|
| App 启动 | 安装 Debug APK，启动主页面并检查 `AndroidRuntime` | 通过，无崩溃 |
| 首页双入口 | 检查首页功能卡片数量和文字 | 通过；只显示“拍摄中心”和“扩展功能”，两项均有独立图标 |
| 三标签导航 | 切换“首页、拍摄、扩展”三个底部标签 | 4.2.0历史基线中原 Ty 页面位于“拍摄”；5.2.2当前版本点击“拍摄”直接进入相机，扩展页保持预留 |
| 拍摄中心当前入口 | 首页点击“拍摄中心”，再点击弹窗“打开功能” | 5.2.2 通过；直接进入相机，未显示原 Ty 拍摄中转页 |
| 搜索模块归类 | 输入 `importphoto`、`videoconcat` | 通过；首页结果仍只显示“拍摄中心”，未增加其他首页卡片 |
| 搜索直接操作 | 点击上述唯一搜索结果 | 通过；分别打开照片导入、视频拼接的系统文件选择器 |
| 改名后搜索 | 长按“照片和视频”改为 `mygallery`；在 Gallery 将“导入照片”改为 `loadpic`，再返回首页搜索新名称 | 历史基线通过；5.2.1 中前者直接进入 Gallery，后者直接打开仅允许图片的系统选择器 |
| 媒体四入口颜色 | 检查导入照片、导入视频、图片拼图、视频拼接 | 通过，统一为蓝底白字 |
| 拍照 | 相机照片模式拍摄 | 通过，写入 `Pictures/Ty/Original/` |
| 录像 | 授予相机/麦克风权限，录制并停止 | 通过，原视频 6155 ms，写入 `Movies/Ty/Original/` |
| 无麦克风降级 | 代码路径在录音权限缺失时不启用音频 | 通过静态检查；未做真机拒绝权限录制 |
| 混合媒体列表 | 同页显示照片、视频、类型、时间及视频 00:06 | 通过 |
| 最新结果排序 | 分离界面显示时间与列表排序时间；导入/编辑结果使用 `max(DATE_ADDED, DATE_MODIFIED)`，同秒按数值 MediaStore ID 倒序 | 通过 |
| 导入照片 | 从 Downloads 选择 `TyImportPhoto.jpg` | 通过，副本位于 `Pictures/Ty/Imported/` |
| 导入视频 | 从 Downloads 选择 `TyImportVideo.mp4` | 通过，副本位于 `Movies/Ty/Imported/`，时长 6155 ms |
| 旧时间照片导入置顶 | 再次导入旧照片生成 `TyImportPhoto (1).jpg` | 通过，自动刷新并显示在第一行 |
| 旧时间视频导入置顶 | 再次导入 `DATE_TAKEN=2026-07-24 04:45:27` 的旧 MP4 | 通过，新副本按本次导入时间置顶，右侧仍显示原拍摄时间 |
| 导入视频打开 | 点击导入视频进入视频编辑页 | 通过，播放器识别 00:06 |
| 照片标注 | 矩形、箭头、文本、颜色、移动、缩放、保存与重开 | 通过 |
| 视频标注 | 在约 417 ms 添加红色矩形 | 通过，默认结束时间为 3417 ms |
| 标记持续时间预览 | 播放/拖动到约 5 秒 | 通过，标记不再显示 |
| 标记项目恢复 | 关闭并重新打开原视频 | 通过，活动时间段内标记恢复 |
| 无 BGM 视频导出 | 导出 H.264/AAC MP4 | 通过，输出 6386 ms，标记实际烧录 |
| 导出定时效果 | 分别检查输出早期帧和约 5 秒帧 | 通过，早期有矩形，后期无矩形 |
| 视频+BGM | 选择 OGG 音频并导出 | 通过，输出 6403 ms；MP4 检出 `vide`/`soun` 处理器及 `avc1`/`mp4a` 轨 |
| 照片+BGM | 照片选择同一音频后保存 | 通过，保留标注 JPEG，并输出 5082 ms MP4；检出 H.264/AAC 轨 |
| 分享类型 | 保存结果后进入系统分享逻辑 | 通过静态及模拟器入口检查，照片为 `image/jpeg`、视频为 `video/mp4` |
| 名称修改 | 选项按压超过 2 秒触发持久化改名 | 通过原有回归；新增拍照/录像/导入/视频工具均已接入同一改名机制 |
| 照片马赛克 | 添加马赛克、移动并缩放后保存，检查输出像素 | 通过，输出 JPEG 的目标区域为真实像素化内容 |
| 照片四角裁剪 | 拖动左上角点后应用并保存 | 通过；输入 2048 × 1152，输出 JPEG 为 1618 × 875 |
| 照片持续时间 | 设置为 7 秒，保存并重新读取项目参数 | 通过，持久化值为 7000 ms；用于照片+BGM 视频 |
| 视频马赛克持续时间 | 添加马赛克并设置 0–3000 ms | 通过，预览及保存项目均保留时间范围 |
| 视频旋转与剪辑 | 旋转 90°，剪辑 500–4500 ms 后导出 | 通过，输出 MP4 时长 4000 ms，尺寸 960 × 540，方向元数据 90° |
| 视频四角裁剪 | 拖动左上角点、应用裁剪并保存 | 通过；生成新 MP4，编码尺寸 1094 × 582、方向元数据 90°、时长 6350 ms |
| 视频裁剪后标注提示 | 应用裁剪后继续查看编辑页 | 通过；保留区域边界持续显示，框外区域变暗 |
| 可视化照片拼图 | 选择 2 张照片，调整 16:9 视窗后保存 | 通过，输出 JPEG 为 2048 × 1152 |
| 可视化视频顺序拼接 | 选择两个视频，调整为 9:16 并保存 | 通过；输出 MP4 时长 12541 ms，编码尺寸 1920 × 1080、方向元数据 90°，显示方向为 1080 × 1920 |
| 图片拼图保存置顶 | 保存 `TY_COLLAGE_EDIT_20260725_145255_648.jpg` | 通过，返回列表后自动显示在第一行 |
| 视频拼接保存置顶 | 保存 `TY_CONCAT_EDIT_20260725_145408_555.mp4`；输出仍携带旧 `DATE_TAKEN` | 通过，按本次保存时间显示在拼图结果上方 |
| 照片再次编辑置顶 | 对拼图结果再次保存生成 `_EDIT_20260725_145818_305.jpg` | 通过，关闭照片弹窗后位于第一行 |
| 视频再次编辑置顶 | 对导入视频再次保存生成 `_EDIT_20260725_145920_286.mp4` | 通过，返回列表后位于第一行 |
| 重启后顺序保持 | 强制停止 App，重新进入“照片和视频”页面 | 通过，保存顺序未改变 |
| 媒体真实文件改名 | 长按媒体名称超过 2 秒，修改并刷新列表 | 通过，MediaStore 文件名实际更新且扩展名保持不变 |

## 8. MediaStore 输出基线记录

测试期间确认的代表性输出：

```text
Movies/Ty/Original/TY_20260724_044515_128.mp4              6155 ms
Movies/Ty/Edited/TY_..._EDIT_20260724_044847_218.mp4       6386 ms
Movies/Ty/Edited/TY_..._EDIT_20260724_045406_247.mp4       6403 ms（视频+BGM）
Movies/Ty/Edited/TY_..._EDIT_20260724_045914_934.mp4       5082 ms（照片+BGM）
Pictures/Ty/Imported/TyImportPhoto.jpg
Movies/Ty/Imported/TyImportVideo.mp4                       6155 ms
Pictures/Ty/Edited/TY_COLLAGE_EDIT_20260725_133506_695.jpg 2048 × 1152
Pictures/Ty/Edited/TY_..._EDIT_20260725_135305_762.jpg     1618 × 875（四角裁剪）
Movies/Ty/Edited/TY_CONCAT_EDIT_20260725_134009_939.mp4    12541 ms（9:16 顺序拼接）
Movies/Ty/Edited/TY_..._EDIT_20260725_135559_897.mp4       6350 ms（四角裁剪）
Pictures/Ty/Imported/TyImportPhoto (1).jpg                 4.1.0 排序回归
Movies/Ty/Imported/TyImportVideo (1).mp4                   DATE_TAKEN 为旧时间，导入后置顶
Pictures/Ty/Edited/TY_COLLAGE_EDIT_20260725_145255_648.jpg 4.1.0 拼图置顶
Movies/Ty/Edited/TY_CONCAT_EDIT_20260725_145408_555.mp4    4.1.0 拼接置顶
```

本节媒体编辑与导出数据来自 4.1.0 的 2026-07-24 至 2026-07-25 回归记录；5.2.2 未修改这些媒体编辑与导出链路。以上为历史模拟器数据，不代表 Redmi Turbo 4 Pro 真机的性能、功耗或稳定性。

## 9. 文件记录内部存储

当前实现将导入和新建记录复制到 App 私有内部存储，SQLite 数据库保存经过根目录校验的路径、类别、格式、时长、可编辑文本和修改时间。

| 类型 | 典型设备路径 |
|---|---|
| Word、Excel、PDF | `/data/user/0/com.percy.typhoto/files/file_records/documents/` |
| 新建或导入语音 | `/data/user/0/com.percy.typhoto/files/file_records/audio/` |
| 新建或导入视频 | `/data/user/0/com.percy.typhoto/files/file_records/video/` |
| 拍摄、导入或编辑后的照片 | `/data/user/0/com.percy.typhoto/files/file_records/photo/` |
| 其他 App 分享的通用文件 | `/data/user/0/com.percy.typhoto/files/file_records/other/` |
| 编辑临时文件 | `/data/user/0/com.percy.typhoto/files/file_records/editing/` |
| 类别与记录索引 | `/data/user/0/com.percy.typhoto/databases/ty_file_records.db` |

普通文件管理器通常不能访问 `/data/user/0/`。用户可见副本必须通过“导出”写入系统文件选择器指定的位置；卸载 App 或清除应用数据会删除私有记录。

## 10. 6.0.0 新布局、统一记录与分享回归

测试设备：Android 16 / API 36 模拟器，`1080 × 2400`、420 dpi。

| 验证项 | 结果 |
|---|---|
| 首页入口 | 通过；首页只显示“拍摄中心、文件记录”，未出现“扩展功能” |
| 底部导航 | 通过；“首页”固定在左侧，“拍摄、文件记录”位于横向滚动区 |
| 页面取消 | 通过；Manifest 和当前导航均无 `GalleryActivity`/扩展页入口，拍摄直接进相机 |
| 文件记录搜索位置 | 通过；搜索框边界位于“记录分类”卡片上方 |
| `3 × 4` 功能区 | 通过；第 1 行新建文字/语音/视频/照片，第 2 行导入文字/语音/视频/图片，第 3 行视频拼接/图片拼图位于第 3、4 列 |
| 搜索筛选 | 输入 `TySharedREADME` 后仅显示匹配记录，不显示无关照片；搜索与数据库格式/类别筛选按逻辑与组合 |
| 新结果可见性 | 通过；拍摄、导入、分享和拼接成功后恢复“全部格式/全部类别”并清空不匹配搜索，最新记录显示在第一行 |
| 首页相机拍照入库 | 通过；拍照后生成 `TY_20260731_151802_449.jpg` 照片记录并置顶 |
| 照片记录编辑 | 通过；点击照片记录进入原标注弹窗，可见标注、马赛克、背景音乐、持续时间、旋转、裁剪、保存和分享入口 |
| 后台语音录制 | 通过；录音前台服务类型为 `microphone`，切换桌面后持续通知存在，返回页面计时连续约 74 秒，停止后 M4A 记录置顶 |
| 分享 JPEG | 通过；Android 分享 URI 导入为照片副本并置顶 |
| 分享通用文件 | 通过；通过系统分享面板导入 `TySharedREADME.md`，显示为其他文件记录 |
| 仅 `Intent.data` 分享 | 通过；不含 `EXTRA_STREAM` 的图片 URI 成功导入 |
| 异常分享 Extra | 通过；字符串伪装的 STREAM/共享 URI 被忽略，Activity 保持运行，`FATAL EXCEPTION` 为 0 |
| 连续分享 | 通过；连续快速发送两个分享 Intent，生成 `(3).jpg` 和 `(4).jpg` 两条记录，未丢失 |
| 分享并发保护 | 通过代码与小文件回归；忙碌状态改为任务计数，排队查询和多个导入全部结束前不会启用返回键。1 GB 以上慢速源仍未做压力测试 |
| 干净构建 | 通过；`clean`、`assembleDebug`、`lintDebug`，0 错误、31 个非阻断警告；单元测试任务为 `NO-SOURCE` |
| 安装与启动 | 通过；最终 APK 覆盖安装成功，`versionCode=15`、`versionName=6.0.0`，冷启动日志无本应用崩溃 |
| 对齐与签名 | 通过；ZIP 对齐校验成功，APK Signature Scheme v2，1 个 Debug 签名者 |

## 11. 6.0.1 记录内容按钮文字适配

| 验证项 | 结果 |
|---|---|
| 根因定位 | 原 `bg_primary_button` 自带上下各 `14dp` 留白，而记录功能按钮仅高 `30dp`，导致文字可访问节点存在但实际绘制区域被压缩 |
| 独立按钮背景 | 通过；新增 `bg_record_action_button.xml`，保留蓝色、圆角和按压态，移除不适合紧凑区域的背景内边距 |
| 文字布局 | 通过；设置水平垂直居中、取消额外字体内边距，视图左右仅保留 `2dp`，上下为 `0dp` |
| 字号自适应 | 通过；按钮文字在 `8–11sp` 之间按可用区域自动缩放，保持单行显示 |
| 默认字体截图 | 通过；`1080 × 2400`、font scale `1.0` 下，10 个蓝色按钮名称全部清晰显示 |
| 大字体截图 | 通过；font scale `1.5` 下，10 个按钮名称仍全部可见，未再次被上下裁掉 |
| 回归截图 | `validation/file_records_actions_text.png`、`validation/file_records_actions_text_large.png` |
| 最终构建 | 通过；干净构建成功，Lint `0 errors, 31 warnings`，测试任务 `NO-SOURCE` |
| 安装启动 | 通过；APK 覆盖安装成功，`versionCode=16`、`versionName=6.0.1`，页面冷启动无本应用崩溃 |

## 12. 7.0.0 扫码模块实现与验证

| 验证项 | 结果 |
|---|---|
| 首页入口 | 通过；首页第三张卡片显示“扫码”及独立图标，既有“打开功能/添加到底部便捷区域”弹窗保持一致，底部横向标签增加扫码入口 |
| 扫码文件页 | 通过；显示渐变标题栏、文件名/条码搜索、扫码快捷按钮、创建时间升降序、文件列表和空状态 |
| 新建菜单 | 通过；右上角“＋”显示“新建文件（扫码计数）”“新建文件（扫码称重）”“新建文件夹”三项 |
| 数据持久化 | 通过；独立 `ty_scan_records.db` 保存文件夹、扫码文件、条码明细、每次扫码的时间/来源日志、数量/重量、备注、自定义字段、图片 URI 和拦截名单；数据库由版本 1 升级到版本 2 后原记录仍可读取，文件删除使用外键级联清理明细与日志 |
| 实时相机页 | 通过；CameraX 虚拟场景预览正常，绿色四角取景框和横向工具区完整，分析器使用 `STRATEGY_KEEP_ONLY_LATEST` |
| 条码/二维码识别 | 通过真实识别闭环；先手输 `TEST-QR-001`，再选择 App 生成的二维码图片，离线 ML Kit 成功识别并将总件数从 1 累加到 2 |
| 扫码辅助工具 | 代码与页面通过；支持扫码枪/手输、中文 OCR 下一帧识别、单张相册、多图批量导入、确认弹窗、手电筒、声音、振动、重复间隔、自动计数和拦截名单 |
| 记录列表 | 通过；显示条码数/总件数、时间筛选、升降序和滚动条目；清空、复制、保存照片、批量生成、继续扫码入口完整 |
| 详情编辑 | 通过；显示内容、格式、时间、复制、生成条形码/二维码、数量、5 项备注及扫码填入、自定义字段、上传照片、删除和保存；同一码再次手输后总件数由 2 增至 3，“日志”弹窗显示录入时间与 `MANUAL` 来源 |
| 码图与截图 | 通过；实际生成 QR PNG、Code128 PNG 到 `Pictures/Ty/ScanCodes/`，记录截图保存到 `Pictures/Ty/ScanRecords/` |
| CSV 导出 | 静态与编译通过；使用系统 `ACTION_CREATE_DOCUMENT` 选择路径，输出 UTF-8 BOM CSV。最终轮未在系统选择器中提交目标文件 |
| 构建与安装 | `assembleDebug`、`lintDebug` 通过，Lint 为 `0 errors, 67 warnings`；测试任务 `NO-SOURCE`。最终 APK 覆盖安装、冷启动成功，日志无本应用 `FATAL EXCEPTION` |
| 证据文件 | `validation/ty_scan_home.png`、`scan_files.png`、`scan_record.png`、`scanner_live.png`、`scan_detail.png`、`import_result.xml`、`scan_log.png`、`scan_log.xml` |

## 13. 7.0.1 拍摄中心绿色取景框验证

| 验证项 | 结果 |
|---|---|
| 预览布局 | 通过；拍照和录像模式均显示绿色四角框，有效区域实测 `1016 × 572`，宽高比约 `1.776` |
| 所见即所得范围 | 通过；`Preview`、`ImageCapture`、`VideoCapture` 使用同一 `UseCaseGroup` 和 `ViewPort`，照片与视频裁切指向相同相机传感器区域 |
| 实拍照片 | 通过；JPEG 原始像素为 `540 × 960`、EXIF Orientation 为 6，按方向显示后为 `960 × 540`，显示宽高比 `16:9`；画面边界与预览框一致 |
| 实录视频 | 通过；MP4 为 `720 × 406`，宽高比约 `1.773`，差异来自编码器偶数像素取整；画面范围与绿色框一致 |
| 原有流程 | 通过；拍照、拍照/录像模式切换、录像开始/停止、媒体登记和文件记录入口均正常 |
| 构建与安装 | `assembleDebug`、`lintDebug` 通过，Lint 为 `0 errors, 67 warnings`；测试任务 `NO-SOURCE`，覆盖安装成功，未发现本应用 `FATAL EXCEPTION` |
| 证据文件 | `validation/camera_frame_photo_preview.png`、`camera_frame_photo_output.jpg`、`camera_frame_video_preview.png`、对应 UI XML |

## 14. 8.0.0 识物功能实现与验证

测试设备：Android 16 / API 36 模拟器，`1080 × 2400`、420 dpi。

| 验证项 | 结果 |
|---|---|
| 首页与导航 | 通过；首页第四张卡片及底部横向标签显示“识物”，卡片沿用打开/便捷入口弹窗、搜索和改名机制 |
| 相机预览 | 通过；后置虚拟相机启动正常，绿色四角框完整显示，页面按钮文字为“识别” |
| 目标圈选 | 通过；识别后在被选目标边界外绘制黄色椭圆，圈选位置与虚拟场景电视区域一致 |
| 离线识别 | 通过；ML Kit 目标检测与图像标签均使用 APK 依赖，识别后显示候选名称与置信度 |
| 联网进度 | 通过；未翻译英文候选触发一行状态，接口原始返回“運動”，当前代码会归一为简体“运动”；调用只包含候选文字，不包含位图或文件 URI |
| 断网降级 | 通过；禁用模拟器网络后显示 `联网查询失败：网络不可用；已保留离线结果`，识别按钮恢复，离线候选及照片仍登记成功 |
| 结果列表 | 通过；图片、名称、分类、登记时间按最新到最早显示，卡片提供重命名、分类、分享、删除 |
| 重命名与分类 | 通过；将最新记录重命名为 `TV_TEST` 并分类为“电子设备”，离开页面再进入后两项仍保留 |
| 分享 | 通过；点击分享后系统分享选择器出现，使用 `FileProvider` 授予只读图片 URI |
| 数据文件 | 通过；图片生成于 `files/object_records/images/`，索引写入 `ty_object_records.db` |
| 构建与安装 | 干净 `clean assembleDebug lintDebug testDebugUnitTest` 通过；Lint 0 错误、81 个非阻断警告，测试任务 `NO-SOURCE`；最终 APK 覆盖安装成功，versionCode 19 / versionName 8.0.0，冷启动无本应用崩溃 |
| 对齐与签名 | 通过；ZIP 对齐校验成功，APK Signature Scheme v2，Android Debug 证书，1 个签名者 |
| 证据文件 | `validation/object_home_entry.png`、`object_recognition_ready.png`、`object_recognition_online.png`、`object_recognition_final.png` 及对应 UI XML |

## 15. Ty 9.0.0 待办与四象限最终验证

测试设备：Android 16 / API 36 模拟器，`1080 × 2400`、420 dpi。

| 验证项 | 结果 |
|---|---|
| 首页入口 | 通过；首页按两列显示拍摄中心、文件记录、扫码、识物、待办五个入口；待办卡片支持“打开功能/添加到底部便捷区域”，底部横向导航新增待办 |
| 待办总览 | 通过；显示已过期、今天、明天、接下来7天、更远、没有日期、已完成七组，计数和展开/收起正常；无任务时不会遮挡分组 |
| 搜索筛选 | 静态与运行检查通过；支持标题/描述/标签搜索，全部、未完成、已完成、重要、有提醒筛选，以及截止时间/重要紧急/修改时间排序 |
| 新建与持久化 | 通过；新建 `Inspect_PLC_Line_1` 并填写描述，保存后进入“没有日期”；强制停止并重启 App 后任务和待办便捷入口仍保留 |
| 详情与操作 | 通过；详情显示标题、描述和当前象限，完成后按钮改为“恢复”，任务从未完成四象限移除；编辑、分享、删除和附件打开路径已检查 |
| 日期、提醒、重复 | 通过；日期选择、具体时间、提醒、每天/每周/每月/每年重复和重复结束日期控件完整；提醒使用 AlarmManager 注册，并在开机/应用更新后重建 |
| 子任务与附件 | 静态与布局检查通过；支持多条子任务勾选、编辑、删除，支持系统文档选择、持久 URI 授权、打开及移除附件索引 |
| 日历 | 静态与布局检查通过；可选择日期筛选当日任务，并以所选日期为默认日期新建任务 |
| 四象限 | 通过；重要且紧急任务进入第一象限；完成后四个象限均显示居中的“没有任务”；各象限列表独立滚动，可打开详情和勾选完成 |
| 构建与安装 | 干净 `clean assembleDebug lintDebug testDebugUnitTest` 通过；Lint 0 Fatal、0 Error、124 个非阻断提示，测试任务 `NO-SOURCE`；最终 APK 覆盖安装成功，versionCode 20 / versionName 9.0.0 |
| 冷启动与崩溃 | 通过；清空日志后依次冷启动首页、打开待办、打开四象限，`AndroidRuntime` 无 Fatal 输出 |
| 对齐与签名 | 通过；ZIP 对齐校验成功，APK Signature Scheme v2，Android Debug 证书，1 个签名者 |

## 16. Ty 10.0.0 扫描与 OCR 文档册最终验证

测试设备：Android 16 / API 36 模拟器，`1080 × 2400`、420 dpi。

| 验证项 | 结果 |
|---|---|
| 首页入口改名 | 通过；首页原“扫码”卡片显示为“扫描”，入口弹窗与便捷区域机制不变，搜索关键词同时保留“扫描/扫码/OCR” |
| 原扫码回归 | 通过；扫描文件页原条码搜索、快捷相机、新建计数/称重/文件夹保持；快捷相机仍进入包含扫码枪/手输、文本识别、批量/相册导入、扫码弹窗、设置和拦截名单的原页面 |
| OCR 文档创建 | 通过；“＋”菜单增加“OCR扫描文档”，命名后直接进入文档册，空状态、页数和识别页数统计完整 |
| 连续拍摄 | 通过；虚拟后置相机显示绿色四角，`Preview` 与 `ImageCapture` 共用 CameraX `ViewPort`；连续拍摄 2 页均保存成功，无需退出相机重进 |
| 页面存储与升级 | 通过；数据库由版本 2 升级到版本 3，新建 `scan_document_pages` 表；页面图片保存到 `files/scan_documents/<文档ID>/`，强制停止并重启后文档名和 2 页记录仍存在 |
| OCR 与页面整理 | 通过静态和布局检查；中文 OCR 模型随 APK 交付，拍摄/导入后逐页识别；文档册提供缩略图、大图预览、OCR 文字修订、上移、下移和删除。虚拟场景没有可识别文字，因此识别内容为空，不代表中文实纸识别率 |
| 多图导入 | 通过代码、编译与系统选择器检查；使用 `OpenMultipleDocuments` 选择多图后复制到文档私有目录并逐页 OCR。最终轮未在系统选择器实际提交外部图片 |
| PDF 导出 | 通过；系统保存选择器写出 2,730,827 字节 PDF，文件头为 `%PDF-1.4`，检测到 2 个页面对象 |
| Word DOCX 导出 | 通过；写出 1,952 字节 DOCX，ZIP 容器包含 `[Content_Types].xml`、关系、属性和 `word/document.xml`，正文 XML 可解析 |
| TXT 与图片 ZIP 导出 | 通过；TXT 含分页标记与 OCR 占位文字；图片 ZIP 为 949,151 字节，包含 `page_001.jpg`、`page_002.jpg` 和 `OCR.txt` |
| 分享 | 通过；选择 PDF 后系统分享面板显示 Quick Share、Messages、Gmail、Drive 和 Print，使用只读 FileProvider URI |
| 构建与安装 | 干净 `clean assembleDebug lintDebug testDebugUnitTest` 通过；Lint 0 错误、132 个非阻断提示，测试任务 `NO-SOURCE`；覆盖安装成功，versionCode 21 / versionName 10.0.0 |
| 对齐、签名与哈希 | 通过；ZIP 对齐校验成功，APK Signature Scheme v2，Android Debug 证书；SHA-256 见第 2 节 |
| 验证证据 | `validation/scan_document_book_10.0.0.png`、`scan_document_capture_10.0.0.png`、`scan_barcode_regression_10.0.0.xml`；四种导出样本位于 `validation/scan_document_exports_10.0.0/` |

## 17. Ty 10.1.0 首页直达与便捷区域移除验证

测试设备：Android 16 / API 36 模拟器，`1080 × 2400`、420 dpi。

| 验证项 | 结果 |
|---|---|
| 首页布局 | 通过；主页仅保留搜索框、五个功能卡片、改名提示和底部导航，界面层级与截图中均无便捷区域；证据为 `validation/home_direct_10.1.0.png` 和同名 UI XML |
| 单击直达 | 通过；拍摄中心、文件记录、扫描、识物、待办分别直接打开 `CameraActivity`、`FileRecordActivity`、`ScanHomeActivity`、`ObjectRecognitionActivity`、`TodoActivity` |
| 弹窗取消 | 通过；五个功能卡片点击后均未出现“打开功能/添加到底部便捷区域”对话框 |
| 搜索与改名回归 | 通过；首页搜索逻辑保留，按住“拍摄中心”2.2秒仍显示名称修改窗口，单击和长按未冲突 |
| 底部导航回归 | 通过；固定“首页”和可横向滑动的“拍摄、文件记录、扫描、识物、待办”入口保留 |
| 构建与安装 | 干净 `clean assembleDebug lintDebug` 通过；Lint 0 错误、132 个非阻断提示；`testDebugUnitTest` 正常完成且项目无单元测试源码（`NO-SOURCE`）；覆盖安装成功 |
| 对齐与签名 | 通过；ZIP 对齐校验成功，APK Signature Scheme v2，Android Debug 证书，1 个签名者 |

## 18. Ty 10.2.0 文件记录缩略图布局验证

| 验证项 | 结果 |
|---|---|
| 卡片比例 | `1080×2400 / 420dpi` 下，缩略图区 `[91,1146][385,1382]`，内容区 `[401,1146][989,1382]`；两者同高 236px，内容宽 588px 为缩略图宽 294px 的 2 倍 |
| Redmi 尺寸模拟 | `1280×2772 / 480dpi` 下，缩略图区宽 352px、内容区宽 706px，两区同高 270px，宽度比约 2.01，全部位于卡片边界内 |
| 照片缩略图 | 通过；列表左侧显示真实照片缩略图，使用 `centerCrop` 填满预览，不影响原文件 |
| Excel 预览 | 通过；左侧显示表格单元格网格预览，右侧格式、文件名、类别、修改时间和四个按钮完整 |
| 其他格式策略 | 代码与布局检查通过；视频使用系统视频缩略图，PDF 渲染第一页，Word/音频/通用文件生成轻量类型和内容预览；读取失败回退为类型文字，不影响打开文件 |
| 横向滚动 | 通过；记录卡片和 `RecyclerView` 均为固定 `match_parent` 宽度，UI 层级中所有条目 `scrollable=false`，不产生左右滑动 |
| 构建检查 | 干净 `clean assembleDebug lintDebug testDebugUnitTest` 通过；Lint 0 错误、134 个非阻断提示；单元测试任务为 `NO-SOURCE` |
| 验证证据 | `validation/file_records_thumbnail_10.2.0.png/xml`、`file_records_thumbnail_multi_10.2.0.png/xml`、`file_records_thumbnail_1280x2772_10.2.0.png/xml` |

## 19. Ty 10.3.0 识物暂存、命名与确认保存验证

测试设备：Android 16 / API 36 模拟器；主要流程为 `1080×2400 / 420dpi`，并补充 `1280×2772 / 480dpi` 布局覆盖。

| 验证项 | 结果 |
|---|---|
| 三项操作布局 | 通过；原全宽“识别”改为同一行的“识别、命名、保存”，1080 宽度下三项边界分别为 `[42,1025][360,1162]`、`[381,1025][699,1162]`、`[720,1025][1038,1162]` |
| 预览名称 | 通过；命名 `Motor01` 后名称节点位于预览框底部 `[32,722][1048,816]`，无背景/外框、白字、整体右对齐，截图中未遮挡绿色四角 |
| 命名拍照暂存 | 通过；点击“命名”后自动取得当前 CameraX 预览帧并显示名称输入框；确认命名后保存按钮启用，但下方列表与私有图片目录均未新增记录 |
| 手动保存 | 通过；点击“保存”后生成 JPEG、写入 SQLite 并刷新列表，结果显示名称、分类和登记时间；保存按钮恢复禁用，结果栏显示“已保存” |
| 识别确认 | 通过；模拟器虚拟场景识别为“运动”后弹出“是否保存识别结果”，按钮明确为“否/是”，弹窗前不会写入列表 |
| 选择“否” | 通过；恢复“识别结果：等待识别”，清除右下角名称和目标圈，保存按钮禁用；操作前后 `object_records/images` 文件数不变 |
| 选择“是” | 通过；生成新的识物 JPEG 和列表记录，右下角保留对象名称，结果栏显示“识别结果：运动（已保存）” |
| 联网补充 | 代码、编译和既有回归通过；低可信候选仍显示联网查询进度，最终只进入待确认状态，不再自动登记 |
| Redmi 尺寸模拟 | 通过；`1280×2772 / 480dpi` 下预览为 `[53,276][1226,936]`，三按钮完整位于 `[48,1169][1232,1325]`，列表区域完整且无横向越界 |
| 最终构建 | `clean assembleDebug lintDebug testDebugUnitTest` 通过；Lint 0 Fatal、0 Error、134 个非阻断警告，项目无单元测试源码（`NO-SOURCE`） |
| 验证证据 | `validation/object-recognition-pending-save/01-initial.png/xml`、`07-named-pending.png/xml`、`09-identify-result.png/xml`、`10-identify-no.png/xml`、`12-identify-yes.png/xml`、`13-object-1280x2772.png/xml` |

## 20. Ty 10.4.0 拍摄页镜头、取景方向与最近结果验证

测试设备：Android 16 / API 36 模拟器，`1080×2400 / 420dpi`。

| 验证项 | 结果 |
|---|---|
| 前后摄切换 | 通过；默认后摄按钮显示“切换前置摄像头”，点击后 CameraX 重新绑定前摄并显示“切换后置摄像头”，再次点击可回到后摄；设备缺少目标镜头时保留当前镜头并提示 |
| 横竖取景 | 通过；横屏取景框边界 `[32,345][1048,917]`，比例约 `16:9`；竖屏取景框边界 `[238,95][842,1168]`，比例约 `9:16`；切换后相机用例重新绑定且按钮恢复可用 |
| 取景与照片输出 | 通过；模拟器竖屏照片在系统查看器中按 `9:16` 方向显示，画面范围与绿色四角一致。JPEG 原始像素按传感器方向存储，并通过 EXIF 方向信息竖向显示 |
| 竖屏录像 | 通过；录制 5.76 秒 MP4，系统播放器按竖屏显示；录像时镜头和方向按钮禁用，停止保存后恢复 |
| 最近结果 | 通过；拍照和录像保存后结果区立即刷新，视频显示时长；列表按最新到最早纵向排列，卡片左侧缩略图、右侧信息宽度为 `1:2`，点击条目进入文件记录 |
| 紧凑控制区 | 通过；模式行、切换行和主操作行从控制区顶部依次排列；返回主页面/拍摄/文件记录主操作行高度为 `68dp`，下方剩余空间用于结果滚动区 |
| Redmi 尺寸模拟 | 通过；`1280×2772 / 480dpi` 下两项切换按钮、三项主操作均完整，结果列表边界 `[30,1951][1250,2688]` 且 `scrollable=true`，无横向越界或文字遮挡 |
| 运行稳定性 | 通过；切换镜头、切换取景、拍照、录像、停止保存和列表刷新过程中未发现本应用 `FATAL EXCEPTION` |
| 验证证据 | `validation/camera-controls-results-10.4.0.png`、`validation/camera-controls-results-10.4.0.xml`、`validation/final-main-10.4.0.xml` |

## 21. Ty 10.5.0 横竖取景自适应与固定控制区验证

测试设备：Android 16 / API 36 模拟器；覆盖 `1080×2400 / 420dpi` 与 Redmi Turbo 4 Pro 对应的 `1280×2772 / 480dpi` 模拟视口。

| 验证项 | 结果 |
|---|---|
| 横屏预览外层 | 通过；`1080×2400` 下黑色预览外层 `[0,63][1080,762]`，绿色 `16:9` 取景框 `[32,126][1048,698]`，四周均保留黑色包围区 |
| 横屏控制区上移 | 通过；控制区从 y=762 开始，拍照/录像、镜头/方向切换和三项主操作均在 y=778–1190 范围内固定显示，最近结果列表从 y=1258 开始 |
| 竖屏预览外层 | 通过；`1080×2400` 下黑色预览外层 `[0,63][1080,1297]`，绿色 `9:16` 取景框 `[211,95][869,1265]`，四周均保留黑色包围区 |
| 竖屏控制区下移 | 通过；控制区从 y=1297 开始，拍照/录像、镜头/方向切换和三项主操作均在 y=1313–1725 范围内固定显示，最近结果列表从 y=1793 开始 |
| 操作区不滚动 | 通过；模式切换、镜头切换、取景方向、返回、快门和文件记录均位于固定控制容器；只有 `camera_recent_records` 使用 `RecyclerView` 独立纵向滚动 |
| Redmi 竖屏模拟 | 通过；预览外层 `[0,72][1280,1482]`、绿色框 `[263,108][1016,1446]`，全部操作位于 y=1500–1971，结果列表 `[30,2047][1250,2688]` |
| Redmi 横屏模拟 | 通过；预览外层 `[0,72][1280,896]`、绿色框 `[36,144][1244,824]`，全部操作位于 y=914–1385，结果列表 `[30,1461][1250,2688]` |
| 最终构建 | `clean assembleDebug lintDebug testDebugUnitTest` 通过；Lint 0 Fatal、0 Error、142 个非阻断提示，项目无单元测试源码（`NO-SOURCE`） |
| 安装、对齐与签名 | 通过；覆盖安装成功，versionCode 26 / versionName 10.5.0；ZIP 对齐成功，APK Signature Scheme v2，Android Debug 证书，1 个签名者 |
| 验证证据 | `validation/camera-landscape-10.5.0.png/xml`、`camera-portrait-10.5.0.png/xml`、`camera-landscape-redmi-10.5.0.png/xml`、`camera-portrait-redmi-10.5.0.png/xml` |

## 22. Ty 10.6.0 相机控制、结果模式与批量分享验证

测试设备：Android 16 / API 36 模拟器；覆盖 `1080×2400 / 420dpi` 与 `1280×2772 / 480dpi`。

| 验证项 | 结果 |
|---|---|
| 曝光刻度 | 通过；左侧竖向刻度与 CameraX 曝光补偿绑定，模拟器从 `EV -6` 到 `EV +6` 状态可变 |
| 闪光灯 | 通过能力分支；无闪光灯模拟器按钮禁用并显示不可用，具备闪光灯时照片切换闪光模式、预览/录像切换补光灯 |
| 变焦刻度 | 通过能力分支；右侧刻度绑定 CameraX 线性变焦，不支持变焦的模拟器显示 `1.0x` 并禁用 |
| 结果模式 | 通过；菜单提供全部、照片、视频、`按时间：最新到最早`、多选和取消多选 |
| 批量分享 | 通过；长按结果信息区进入勾选，选择后可打开保存到本地、蓝牙、微信、企业微信、其他应用、取消面板 |
| 缩略图编辑 | 通过；照片缩略图打开“照片标注”，视频缩略图打开视频编辑页，卡片其他位置仍可选择或打开文件记录 |
| 固定控制区 | 通过；横、竖取景模式下曝光、闪光、变焦、模式和拍摄按钮均固定在首屏，结果列表独立滚动 |
| 验证证据 | `validation/camera-final-10.6.0.*`、`camera-mode-menu-10.6.0.*`、`camera-selection-10.6.0.*`、`camera-batch-share-panel-10.6.0.*`、`camera-thumbnail-editor-10.6.0.*`、`camera-redmi-horizontal/vertical-10.6.0.*` |

## 23. Ty 10.7.0 倒记提醒后台触发验证

测试设备：Android 16 / API 36 模拟器；提醒触发测试使用 `1080×2400 / 420dpi`，布局补充覆盖 `1280×2772 / 480dpi`。

| 验证项 | 结果 |
|---|---|
| 首页入口 | 通过；“倒记提醒”位于“待办”右侧，点击直接进入；Redmi 模拟视口下六个功能块完整无越界 |
| 新建与持久化 | 通过；可编辑标题、备注、日期和时间，SQLite 保存后显示实时倒计时；重启应用仍可读取 |
| 精确提醒登记 | 通过；授予权限后 `dumpsys alarm` 显示 `RTC_WAKEUP`、`window=0`、标签 `com.percy.typhoto.COUNTDOWN_REMINDER` |
| 退出后提醒 | 通过；使用 `run-as` 结束 Ty 实际进程后确认 PID 消失、系统闹钟仍存在；到期时系统重新启动应用进程并显示高重要性悬浮通知 |
| 到期弹窗 | 通过；点击悬浮通知进入专用提醒页，显示标题、备注和到期时间；点击“我知道了”取消持续通知 |
| 系统权限 | 通过；页面提供精确提醒权限和弹窗/通知设置入口；无 App 内全局关闭开关，通知限制交由 Android 系统管理 |
| 重启恢复代码 | 通过清单、编译和静态检查；`BOOT_COMPLETED`、App 更新、时间/时区及精确权限变化会重新登记未到期提醒。未做实体手机断电重启实测 |
| Redmi 布局 | 通过；`1280×2772 / 480dpi` 首页与倒记提醒页标题、权限卡、新建按钮和记录卡全部在屏幕范围内 |
| 最终构建 | `assembleDebug`、`lintDebug`、`testDebugUnitTest` 通过；Lint 0 错误、157 个非阻断警告，测试任务 `NO-SOURCE` |
| 安装、对齐与签名 | 通过；覆盖安装成功，versionCode 28 / versionName 10.7.0；ZIP 对齐成功，APK Signature Scheme v2，1 个签名者 |
| 验证证据 | `validation/home-countdown-10.7.0.*`、`countdown-page-10.7.0.*`、`countdown-editor-10.7.0.*`、`countdown-background-alert-10.7.0.*`、`countdown-alert-detail-10.7.0.*`、`home-countdown-redmi-10.7.0.*`、`countdown-page-redmi-10.7.0.png` |

## 24. Ty 10.8.0 录屏截图与悬浮控制验证

测试设备：Android 16 / API 36 模拟器；覆盖 `1080×2400 / 420dpi` 与 Redmi Turbo 4 Pro 对应的 `1280×2772 / 480dpi` 模拟视口。

| 验证项 | 结果 |
|---|---|
| 首页入口 | 通过；“录屏截图”位于“待办”下一行左侧，点击直接进入授权流程；首页搜索可检索录屏、截图、截屏和悬浮控制关键词 |
| 系统授权 | 通过；首次会话先检查悬浮窗权限，再使用整屏 `MediaProjection` 系统确认；拒绝时不启动捕获。API 34+ 每次新会话均重新请求授权，未复用旧令牌 |
| 隐藏 Ty 与悬浮栏 | 通过；授权后 Ty 任务退到后台，桌面最下方显示半透明控制栏，黑字完整显示“返回录屏截图页面、截屏、录屏、保存/分享” |
| 截屏 | 通过；悬浮栏和页面顶部均能触发。修复 ImageReader 空闲缓冲占满问题后，持续排空缓冲并只保存请求后的下一帧；实际生成 1080×2400 JPEG，悬浮栏未进入最终截图 |
| 录屏 | 通过；悬浮栏开始和停止录屏后生成 H.264 MP4，实测记录时长 4 秒并能生成视频缩略图。当前为无声录屏，不采集系统或麦克风音频 |
| 记录列表 | 通过；按最新到最早显示，左侧真实缩略图，右侧显示截图/录屏、文件名、分类、记录时间及视频时长；记录同时写入统一文件记录 SQLite 数据库 |
| 多选与批量分享 | 通过；长按非缩略图信息区后右侧出现勾选框，点击可选中/取消；录制模式含全部、仅截图、仅录屏、按时间最新到最早、分享最近文件、进入多选、全选、批量分享和退出多选 |
| 分享路径 | 通过；批量分享面板显示保存到本地、蓝牙、微信、企业微信、其他应用和取消；保存到本地继续调用系统目录选择器 |
| 缩略图编辑 | 通过；点击截图缩略图打开既有“照片标注”弹窗并显示修改、保存、分享；视频缩略图路由到既有视频编辑页 |
| Redmi 尺寸模拟 | 通过；`1280×2772 / 480dpi` 下首页七个功能块完整，录屏截图页四个顶部操作、状态、悬浮启动按钮和四张记录卡完整，无横向越界或遮挡 |
| 稳定性 | 通过；授权、截屏两次、4 秒录屏、停止、返回页面、长按选择、分享面板及编辑弹窗流程未发现本应用 `FATAL EXCEPTION` |
| 最终构建 | `clean assembleDebug lintDebug testDebugUnitTest` 通过；Lint 0 Fatal、0 Error、163 个非阻断警告，项目无单元测试源码（`NO-SOURCE`） |
| 安装、对齐与签名 | 通过；最终 APK 覆盖安装和冷启动成功，versionCode 29 / versionName 10.8.0；ZIP 对齐成功，APK Signature Scheme v2，Android Debug 证书，1 个签名者 |
| 验证证据 | `validation/screen-capture-home-10.8.0.*`、`screen-capture-overlay-10.8.0.png`、`screen-capture-records-10.8.0.*`、`screen-capture-selection-10.8.0.*`、`screen-capture-mode-menu-10.8.0.*`、`screen-capture-batch-share-10.8.0.*`、`screen-capture-thumbnail-editor-10.8.0.*`、`screen-capture-output-10.8.0.jpg`、`screen-record-output-10.8.0.mp4`、`screen-capture-redmi-10.8.0.*` |

## 25. Ty 10.9.0 可拉伸捕获区、录屏音频与删除历史验证（10.9.1 已废止框选方案）

测试设备：Android 16 / API 36 模拟器，显示条件 `1080×2400 / 420dpi`。

| 验证项 | 结果 |
|---|---|
| 截屏按钮样式 | 通过；页面顶部“截屏”与同一行按钮统一使用 `14sp` 上限、`9sp` 下限和 uniform 自动缩放，无单独异常字号 |
| 四角捕获区 | 通过；全屏覆盖层显示绿色四角与框外遮罩，四个独立角点可拖动并持久保存；实测拖动右下角后捕获边界立即更新 |
| 截图裁剪 | 通过；实测输出 `859×1718` JPEG，未包含顶部系统共享状态、绿色角框、框外遮罩或底部悬浮控制栏 |
| 音频分步确认 | 通过；开始录屏依次显示“录屏音频 1/2”内部播放音频和“录屏音频 2/2”外部麦克风语音，可分别选择是/否；权限拒绝路径提供继续无声录屏 |
| 音视频合成 | 通过；同时选择两路音频后完成约 7 秒录屏，最终 MP4 为 H.264 `1376×688` 视频轨 + AAC 44.1 kHz 双声道音轨，文件大小 1,062,779 字节；原始视频与 WAV 临时文件在处理后清理 |
| 录屏裁剪 | 通过；录屏停止后使用与截图相同的持久化框选区域由 Media3 转码，输出尺寸与完整屏幕不同，底部悬浮栏和顶部共享状态位于裁剪区域外 |
| 录制模式菜单 | 通过；保留全部、截图/录屏筛选、最新排序、分享和多选，并新增“删除”“批量删除”两个独立入口 |
| 单个删除 | 通过；从当前筛选结果选择目标，二次确认后实际删除文件与 SQLite 索引，列表刷新且文件不再显示 |
| 批量删除 | 通过；长按信息区选择文件后显示“确认批量删除”和数量，确认后实际删除所选文件并退出多选；未选文件时会提示先勾选 |
| 构建与静态检查 | `assembleDebug`、`lintDebug`、`testDebugUnitTest` 通过；Lint 0 Fatal、0 Error、168 个非阻断警告，单元测试任务 `NO-SOURCE` |
| 安装、对齐与签名 | 通过；最终交付 APK 覆盖安装和冷启动成功，versionCode 30 / versionName 10.9.0；ZIP 对齐成功，APK Signature Scheme v2，1 个签名者 |
| 运行稳定性 | 通过；授权、框选、截图、双音频录屏、转码、单删、批删和冷启动流程未发现本应用 `FATAL EXCEPTION` |
| 验证证据 | `validation/screen-capture-crop-overlay-10.9.0.*`、`screen-capture-crop-resized-10.9.0.png`、`screen-capture-cropped-output-10.9.0.jpg`、`screen-capture-audio-*-final-10.9.0.xml`、`screen-capture-cropped-audio-output-10.9.0.mp4`、`screen-capture-delete-*-10.9.0.xml`、`screen-capture-after-batch-delete-10.9.0.xml` |

10.9.1 回归时确认：10.9.0 把屏幕坐标归一化裁剪值直接应用到带旋转元数据的视频，纵横尺寸交换后会导致左右画面被裁掉；分享复用了同一受损文件。该框选与裁剪实现已从当前源码中删除，以上内容仅作为历史验证记录，不代表 10.9.1 当前行为。

## 26. Ty 10.9.1 录屏完整画面修复与取消框选验证

测试设备：Android 16 / API 36 模拟器，显示条件 `1080×2400 / 420dpi`。

| 验证项 | 结果 |
|---|---|
| 框选功能取消 | 通过；已删除录屏截图专用四角覆盖控件、四角触点、遮罩、坐标持久化及 Media3 `Crop` 效果；录制界面不再显示可拉伸框选区 |
| 完整截图 | 通过；悬浮栏触发截图后输出 `1080×2400` JPEG，与系统屏幕完整尺寸一致；截图前临时隐藏 Ty 悬浮栏，最终文件未包含该栏 |
| 完整录屏 | 通过；最终代码实测录制 11 秒，最终 MP4 视频轨为 H.264 `1920×864`（竖屏旋转元数据），不再出现 10.9.0 的 `1376×688` 裁剪尺寸；应用内视频标注页显示左右边界完整 |
| 音轨 | 通过；同时选择内部播放音频与麦克风后，最终 MP4 检出 AAC 44.1 kHz 双声道音轨 |
| 录制控制栏 | 通过；开始录屏时先隐藏底部 Ty 控制栏并等待窗口刷新后再启动编码器，视频 00:00 首帧不含控制栏；持续通知显示“停止录屏”，停止并完成合成后控制栏自动恢复 |
| 打开与分享 | 通过；最新记录显示 00:11 时长，点击缩略图打开视频标注页并显示“裁剪：完整画面”；点击分享可进入保存到本地/蓝牙/微信/企业微信/其他应用面板，选择其他应用后打开 Android 系统分享选择器 |
| 源码检查 | 通过；录屏截图模块无 `ScreenCaptureCropOverlayView`、`normalizedCaptureCrop`、`screen_capture_crop` 或 Media3 `Crop` 引用；照片/普通视频编辑模块原有裁剪功能不受影响 |
| 构建与静态检查 | `clean assembleDebug lintDebug testDebugUnitTest` 通过；Lint 0 Fatal、0 Error、165 个非阻断警告，单元测试任务 `NO-SOURCE` |
| 安装、对齐与签名 | 通过；最终交付 APK 覆盖安装和冷启动成功，versionCode 31 / versionName 10.9.1；ZIP 对齐成功，APK Signature Scheme v2，Android Debug 证书，1 个签名者 |
| 运行稳定性 | 通过；截图、双音频整屏录制、通知停止、合成、应用内打开、系统分享、覆盖安装和冷启动流程未发现本应用 `FATAL EXCEPTION` |
| 验证证据 | `validation/screen-capture-full-frame-output-10.9.1.jpg`、`screen-capture-during-record-first-second-10.9.1.png`、`screen-capture-full-frame-first-frame-clean-10.9.1.mp4`、`screen-capture-editor-clean-first-frame-10.9.1.png`、`screen-capture-share-panel-10.9.1.png`、`screen-capture-share-chooser-10.9.1.png` |

## 27. Ty 10.9.2 录屏控制栏常驻与视频声音验证

测试设备：Android 16 / API 36 模拟器，显示条件 `1080×2400 / 420dpi`；文件音频解码另使用 Windows Media Player 与默认输出端点峰值计量。

| 验证项 | 结果 |
|---|---|
| 录屏控制栏常驻 | 通过；开始录屏、录制中和停止入口均保持底部半透明控制栏可见，录制按钮在启动中和录制中显示“停止录屏” |
| 控制栏停止录制 | 通过；直接点击常驻控制栏“停止录屏”后完成停止、双路音频合成、记录登记和页面刷新，生成 `TY_SCREENRECORD_20260815_141955_843.mp4`，时长 00:29 |
| 完整画面 | 通过；输出 MP4 视频轨为 H.264 `1920×864` 并带竖屏旋转元数据，打开后画面边界完整；常驻控制栏随完整屏幕一并录入，符合当前需求 |
| 音频容器 | 通过；输出文件包含 AAC 44.1 kHz、双声道、约 132 kbps 音轨 |
| 非静音解码 | 通过；Windows Media Player 正常打开并播放；播放前基线 Max/Avg 为 `0.00010/0.00007`，播放 MaxPeak/AvgPeak 为 `0.00354/0.00221`，约为基线的 32–35 倍，确认存在可解码的非静音音频 |
| 应用内音轨选择 | 通过；打开最新录屏进入“视频标注”页并播放，日志为 `audioSelected=true, groups=2`，说明 ExoPlayer 已选中音频轨 |
| 音频焦点与输出 | 通过；`dumpsys audio` 显示 Ty 以 `USAGE_MEDIA / CONTENT_TYPE_MOVIE` 获得音频焦点；`media.audio_flinger` 显示本应用 44.1 kHz 立体声 AudioTrack 为 `active=yes` 且未静音 |
| 播放器修复 | 通过；播放器显式设置媒体/电影音频属性、请求音频焦点、音量 1.0，并启用耳机拔出暂停处理；新增无音轨、媒体音量为零和播放错误提示及日志 |
| 构建与静态检查 | `clean assembleDebug lintDebug testDebugUnitTest` 通过；Lint 0 Fatal、0 Error、165 个非阻断警告，单元测试任务 `NO-SOURCE` |
| 安装、对齐与签名 | 通过；最终 APK 覆盖安装和冷启动成功，versionCode 32 / versionName 10.9.2；ZIP 对齐成功，APK Signature Scheme v2，Android Debug 证书，1 个签名者 |
| 运行稳定性 | 通过；授权、双音频确认、控制栏常驻、控制栏停止、合成、应用内播放、覆盖安装及冷启动未发现本应用 `FATAL EXCEPTION` 或 ANR |
| 验证证据 | `validation/screen-capture-recording-overlay-10.9.2.png`、`screen-capture-video-playing-10.9.2.png`、`screen-capture-overlay-audio-output-10.9.2.mp4`、`home-final-10.9.2.png` |

## 28. Ty 10.10.0 文档编辑器与主题功能源码验证

| 验证项 | 结果 |
|---|---|
| 紧凑整屏编辑 | 通过源码与资源构建；顶部栏 52dp、文件信息 48dp、主操作栏 44dp，编辑工作区使用剩余整屏高度；“格式”和“更多”工具栏按需展开，不再依赖横向滚动显示主操作 |
| Word 基础工具 | 通过编译；实现撤销/恢复、标题 1–3、正文、粗体、斜体、下划线、删除线、字号、字色、高亮、左/中/右对齐、项目符号和缩进；富文本通过 Ty 内部格式持久化并转换为 DOCX 运行属性 |
| Markdown | 通过编译；新建与导入支持 `.md`、`text/markdown` 和 `text/x-markdown`，预览支持标题、列表、引用、粗体、行内代码和代码块 |
| 白天/暗黑模式 | 通过编译；Word、Excel、新建 PDF 与 Markdown 共用持久化主题开关，编辑表面、预览文字、Excel 网格、顶部栏与系统栏同步切换 |
| PDF 边界 | 保持既有约束；新建 PDF 可编辑，导入 PDF 继续只读，预览保留文档白色页面，不反色破坏原始内容 |
| 干净构建 | `clean assembleDebug lintDebug testDebugUnitTest` 通过；Lint 0 Fatal、0 Error、168 个非阻断警告，单元测试任务 `NO-SOURCE` |
| APK | `Ty-10.10.0-debug.apk`，138,024,931 字节；SHA-256 `E5815BA47AC82FCCAD9CD843F71C93BCC1F21BA512A4C2A8F7B8B0B06107ACE3` |
| 运行验收 | 未执行；当前 `emulator-5554` 为 `offline`，本节不声明界面点击、真实 DOCX 外部应用显示或 Redmi Turbo 4 Pro 真机适配已经验收 |

## 29. Ty 10.11.0 OCR 扫描与 Word 归档源码验证

| 验证项 | 结果 |
|---|---|
| 入口名称 | 通过资源检查；新增菜单、默认名称和列表类型统一显示“OCR扫描” |
| 单拍与连拍 | 通过编译；进入相机前选择单拍/连拍，拍摄页可切换，单拍成功后自动返回，连拍点击完成后返回 |
| 拍摄方向 | 通过源码检查；CameraX `targetRotation` 跟随物理方向，保存后按 EXIF 旋转规范化图片像素 |
| 原色与扫描黑白 | 通过编译；拍摄页可选择原色或扫描黑白，扫描黑白使用局部自适应二值化输出纯白背景和黑色文字/线条，不使用普通灰度；PDF 导出分别提供原色 PDF 与扫描黑白 PDF |
| PDF 命名 | 通过编译；保存 PDF 前先输入名称，再调用 Android 系统文件创建器选择路径 |
| Word 归档 | 通过编译；可新建 DOCX 或把本次单拍/连拍页面的 OCR 文字追加到已有 DOCX，并保留已有 Ty 富文本内容 |
| Word 文件夹 | 通过编译；复用文件记录类别作为 Word 文件夹，支持未分类、选择、新建和重命名 |
| 构建与 APK | `clean assembleDebug lintDebug testDebugUnitTest` 通过；Lint 0 Fatal、0 Error、169 个非阻断警告，单元测试任务 `NO-SOURCE`；APK 137,044,915 字节 |
| 运行验收 | 未执行；本节不声明 Redmi Turbo 4 Pro 真机方向、相机、系统文件选择器或外部 Word 显示已经验收 |

## 30. 未验证与风险

- 未在 Redmi Turbo 4 Pro / HyperOS 真机验证前后摄切换、横竖取景方向、打孔/状态栏区域、录音质量、蓝牙、微信及企业微信接收。
- 模拟器以无实体音频设备方式运行，因此未对录像现场声音质量作结论。
- 超长、4K 或特殊编码视频尚未进行兼容性和压力测试；导出期间应保持 App 在前台。
- 当前 APK 为 Debug 签名；正式交付给终端用户或上架前，必须配置发布签名并完成隐私与合规检查。
- 识物当前是通用模型，不是面向工业零件或设备型号训练的专用模型。模拟器电视画面离线候选为 `Sports`，说明高置信度也可能受屏幕内容干扰；未经现场样本测试，不应把它当成工业视觉验收或资产型号识别结果。
- 联网补充仅把离线英文候选词发送给 MyMemory 术语服务，不上传照片，也不进行第二次云端图像识别；它能补充中文名称，但不能可靠纠正离线候选本身。外部服务还存在限流、超时、停止服务和翻译偏差风险。
- 扫码模块已完成离线二维码图片识别与重复计数验证；模拟器虚拟相机无法覆盖真实商品包装反光、运动模糊、弱光、超远距离和污损条码，需在 Redmi Turbo 4 Pro 上使用现场样本测识别率与对焦速度。
- OCR 文档册已验证连续拍摄、页面持久化及四种格式导出，但未使用真实纸张/书本样本统计中文 OCR 正确率，也未覆盖曲面书页展平、自动边缘检测、透视校正、阴影去除或 100 页以上压力场景；这些能力不应视为已实现。
- 10.1.0 已移除主页便捷区域、拖放和功能管理弹窗；尚未在 Redmi Turbo 4 Pro / HyperOS 真机验证首页单击、2 秒改名、TalkBack 和大字体。
- 文件记录模块已完成最终构建、安装启动和主要端到端流程验证，但没有覆盖整机异常断电、超长文件或批量大文件压力场景。
- 半高卡片中的格式、时长、类别和修改时间使用10sp，Lint会给出4个`SmallSp`可访问性提示；默认系统字体比例下已验证无裁切，大字体模式尚未完成真机验收。
- 文件记录相关编辑页按竖屏设计并锁定竖屏；尚未在 Redmi Turbo 4 Pro / HyperOS 真机验证打孔区、大字体、真实录音质量、长视频编辑及第三方分享目标。
- DOCX 编辑主要处理正文段落；XLSX 界面按单元格编辑，内部轻量模型使用制表符分列、换行符分行。复杂样式、公式计算、宏、批注、修订、图表和嵌入对象不在轻量编辑范围内，保存后不能承诺原排版无损。
- 5.1.0 新导入 PDF 仅预览原始页面，不提取或编辑正文，当前仅预览前 6 页。旧版数据库无法可靠区分历史新建和导入 PDF，因此升级前已有 PDF 不会被强制锁定为只读。
- 导入记录是源文件的私有副本，不会随源文件变化自动同步；保存会替换受管副本。重要或复杂文件应先导出备份。
- 音频裁剪统一转码为 AAC/M4A；特殊音视频编码是否能预览、裁剪或转码取决于 Android/Media3 解码支持。
- App 私有记录在卸载或清除数据后不可恢复；当前没有应用内回收站、云同步或自动外部备份。
- 语音新建已改为带持续通知和 WakeLock 的麦克风前台服务；API 36 模拟器已验证切换桌面后继续录音。Redmi Turbo 4 Pro / HyperOS 的省电策略、锁屏 10 分钟及后台 30 分钟稳定性仍需真机验收。
- 系统在大文件导出过程中强杀进程时，目标文档 URI 仍可能留下不完整文件；重要文件导出后应重新打开检查。
- 删除操作使用专用恢复目录和启动恢复逻辑协调受管文件与 SQLite；模拟器已验证正常删除无残留，但整机断电、文件系统损坏等极端场景仍未做破坏性测试。
- 待办提醒使用 `AlarmManager.setAndAllowWhileIdle`，会受 HyperOS 省电策略、通知权限和系统调度影响，属于允许系统延迟的提醒，不承诺秒级准点；Redmi Turbo 4 Pro 锁屏、重启和省电模式下仍需真机验证。
- 倒记提醒在有精确闹钟权限时使用 `setExactAndAllowWhileIdle`，普通退出、划掉任务或进程被清理不影响已登记提醒；但用户在系统设置中“强行停止”应用后，Android 会冻结该应用，必须重新打开 Ty 才能继续接收，这是系统安全限制，应用不能绕过。
- Android 14 及以上会单独管理精确闹钟和全屏通知权限；设备解锁使用中通常显示悬浮通知，锁屏时才可能打开全屏提醒。HyperOS 的通知样式、自启动、省电白名单和锁屏行为仍需 Redmi Turbo 4 Pro 真机验收。
- 录屏截图的屏幕共享授权和“显示在其他应用上层”授权必须由用户在系统界面确认，App 无权自动授予；Android 14 及以上每次新的捕获会话都要重新确认。系统共享/麦克风隐私指示和按当前要求常驻的 Ty 控制栏会进入完整屏幕录制文件，Ty 不能关闭 Android 的实时隐私提示。
- 内部播放音频仅能捕获允许 `AudioPlaybackCapture` 的应用；DRM、通话、受保护视频或明确禁止捕获的应用可能静音或黑屏。Redmi Turbo 4 Pro / HyperOS 的悬浮窗入口、大字体、横竖屏切换、双音频混合质量、长时间录屏、后台限制及第三方分享仍需真机验证。
- 待办附件保存的是系统文档 URI 索引，不复制附件内容；如果源文件被删除、移动，或原文档提供方撤销授权，附件可能无法再次打开。
- 待办数据库位于 App 私有空间，卸载 App 或清除应用数据会删除任务；当前版本没有云同步、跨设备同步和回收站，重要任务需通过分享或系统备份留存。
