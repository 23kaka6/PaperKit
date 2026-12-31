<p align="center">
  <img src="src/main/resources/static/logo.svg" width="68" height="68" alt="">
</p>

<h1 align="center">PaperKit · 文档工作台</h1>

<p align="center">
  在本机转换文档、整理 PDF、编辑正文和签名，也可以通过 API 提取 Markdown 与结构化内容。
</p>

<p align="center">
  <code>Java 17+</code> &nbsp; <code>Spring Boot 3</code> &nbsp; <code>PP-OCRv6 Small</code> &nbsp; <code>REST API</code> &nbsp; <a href="LICENSE"><code>MIT License</code></a>
</p>

<p align="center">
  <a href="#quick-start">快速启动</a> ·
  <a href="#features">功能与格式</a> ·
  <a href="#pdf-editor">编辑与签名</a> ·
  <a href="#api">接口调用</a> ·
  <a href="#configuration">配置</a> ·
  <a href="#architecture">代码结构</a> ·
  <a href="#faq">常见问题</a> ·
  <a href="#license">开源协议</a>
</p>

![PaperKit 工作台首页，包含四类工具和八个快捷转换入口](docs/images/workbench.png)

<p align="center">
  <a href="docs/images/mobile.png">手机布局</a> &nbsp;·&nbsp;
  <a href="docs/images/split.png">选页拆分</a> &nbsp;·&nbsp;
  <a href="docs/images/editor.png">正文编辑</a>
</p>

<a name="quick-start"></a>

## 快速启动

网页、接口和 OCR 模型随一个 JAR 分发。按下面的方式启动后，文件由本机服务处理，无需配置数据库、云端密钥或 Node.js。

### 从源码运行

在项目根目录使用 **JDK 17 或更高版本** 和 **Maven 3.9**。首次构建需要能访问 Maven 仓库或已有依赖缓存。请保留 `vendor/maven` 和 `src/main/resources/ocr` 中的文件。

```sh
mvn package
java -Xmx768m -jar target/pdf-parser-1.0.0.jar --server.address=127.0.0.1 --server.port=15008
```

打开 **[本机工作台](http://127.0.0.1:15008/)**，选择「格式转换 → 使用示例 → 开始转换」，即可下载一份可编辑的 Word 文档。

> [!TIP]
> Windows 完成构建后，可以双击 [start-paperkit.cmd](start-paperkit.cmd) 启动。保持控制台开启，按 <kbd>Ctrl</kbd> + <kbd>C</kbd> 停止服务。

<details>
<summary><strong>端口、启动脚本与健康检查</strong></summary>

**端口约定**　本文统一使用 `15008`。直接运行 JAR 且未设置端口时，[application.yml](src/main/resources/application.yml) 的默认值是 `15003`。更换端口后，浏览器地址和命令中的端口需要一起修改。

启动脚本先读取 `JAVA_HOME`，也支持本机的 `.runtime/java-home.txt` 和 PATH 中的 Java。默认使用 768 MiB Java 堆和 4 个 OCR 线程。若已有 `PORT` 或 `PPOCR_BENCH_THREADS` 环境变量，脚本沿用现有值。

```sh
curl -fsS http://127.0.0.1:15008/actuator/health
curl -fsS http://127.0.0.1:15008/api/v1/tools/status
```

健康检查应返回 `{"status":"UP"}`。工具状态中的 `office` 表示是否找到了 LibreOffice 可执行文件，`maxFileMB` 为单文件上传上限。OCR 在首次识别时加载，可使用扫描文件单独验证。

</details>

<a name="features"></a>

## 功能与格式

| 操作 | 输入与输出 | 如何选择 |
|---|---|---|
| PDF 转 Word | PDF → DOCX | 默认「保留原分页」适合核对原件。「连续编辑」适合增删、改写长段落 |
| PDF 转 Markdown | PDF → MD | 提取标题、正文和规则表格，可用于全文检索和知识库导入 |
| PDF 转 Excel | PDF → XLSX | 每页一个工作表。识别结果按列排列，建议复核复杂表头、跨行单元格和数字 |
| PDF 转 PPT | PDF → PPTX | 原版式将每页渲染为一张整页图。可编辑模式以文字重排，可能改变分页 |
| Office 转 PDF | DOC、DOCX、XLS、XLSX、PPT、PPTX → PDF | 优先使用本机 LibreOffice。工作表按一页宽度适配，高度可跨页 |
| Markdown 转 PDF | MD、Markdown → PDF | 支持标题、列表、代码和基础管道表格，忽略外部图片 |
| 合并 PDF | 2 至 10 个 PDF → PDF | 按列表从上到下合并，可用箭头调整文件顺序 |
| 拆分 PDF | PDF → PDF 或 ZIP | 勾选页面合为一份、逐页导出，或按自定义范围分组 |
| 编辑 PDF | PDF → PDF | 调整页面、修改原生文字、填写横线、添加标注、高亮和签名 |
| 通用解析 API | PDF、Office、TXT、MD、PNG、JPEG → JSON | 返回 Markdown 和内容块。网页的快捷转换入口只展示上方支持的转换方向 |

**文档还原程度**　Word 导出会根据原生横排文字的基线、字号和间距重建可编辑段落，尽量保留缩进、粗斜体、分页和网页链接。连续编辑模式会尝试接回跨页断句，并让粗体标题跟随下文。扫描页、表格页和特殊文字方向可能采用文字重排。字体替换、复杂多栏、插图和浮动对象会影响最终效果。

### 选页拆分

缩略图每组展示 10 页。点击页面切换选择，点击放大镜检查大图。全选、反选和清空作用于整份文档。选择「选中页合成一份 PDF」时按原始页序导出。自定义范围中的 `1-3, 5, 8-10` 会生成三份文件，打包为 ZIP。

> [!NOTE]
> **处理记录**　单文件最多 10 MB。当前标签页暂存最近 10 份处理结果，切到「处理记录」再返回工作台可继续当前操作。刷新或关闭标签页会丢失未保存的修改和下载记录。更换工具前请先保存需要的结果。

<a name="pdf-editor"></a>

## 编辑与签名

<details>
<summary><strong>查看 PDF 编辑器截图</strong></summary>

![使用内置示例编辑 PDF 正文、页面和签名](docs/images/editor.png)

</details>

1. **先整理页面。** 插入空白页、前移、后移、删除或旋转页面。已有标注时，先移除本页标注再旋转。

2. **再编辑文字。** 点击可识别的原生横排文字，输入、删除或按 <kbd>Enter</kbd> 换行。<kbd>Tab</kbd> 切换段落，双击空白处插入独立段落。选中正文后可改字号、粗体、斜体和颜色，也可以撤销、重做或还原本段。

3. **检查排版。** 点击段落外查看实际排版。编辑器会在原页内移动后文，小幅溢出时优先调整段间空白。剩余内容放在新增续页，原有后续页独立保留。页码、底部表单和手动标注通常保持原位。蓝色横线只支持单行填写。

4. **最后签名。** 在签署位置附近点击「添加签名」，输入姓名、选择字体或使用鼠标和触屏书写。选好墨色后点击「添加到页面」。拖动签名定位，拖右下角缩放，方向键微调，<kbd>Shift</kbd> 加方向键可加大步长。按 <kbd>Delete</kbd> 或点叉号删除。

5. **保存并下载。** 保存会将透明签名图案写入对应页面，原有可选文字仍保留。签名面板关闭时清空草稿。每份文件最多添加 50 个签名。

扫描页没有可直接修改的原生文字时，可以插入独立段落、添加标注或先通过 OCR 转为 Word。多栏、混合字体、表格和带固定图形的页面请在导出后复核。

> [!IMPORTANT]
> 可见签名不含数字证书，编辑文件可能影响已有的数字签名。覆盖文字、添加高亮或涂写均不能保证彻底删除敏感内容。

<a name="api"></a>

## 接口调用

下列示例使用本机服务和当前目录下的示例文件。PowerShell 中可以用 `curl.exe` 代替 `curl`。调用工具接口时，每次请求都需提交原文件。JSON 参数以表单字符串传递，无需先在服务器创建文档会话。

| 用途 | 请求 | 返回结果 |
| --- | --- | --- |
| 查看服务状态 | `GET /api/v1/tools/status` | Office 引擎可用性、上传上限 |
| 解析文档 | `POST /api/v1/documents/parse` | Markdown、页数、内容块及位置 |
| 转换文档 | `POST /api/v1/tools/convert` | 转换后的文件 |
| 整理与编辑 PDF | `POST /api/v1/tools/{名称}` | PDF、ZIP、预览图或页面数据 |

### 常用请求

```sh
# PDF 转可连续编辑的 Word
curl -f -F "file=@report.pdf" -F "target=docx" -F "word=flow" http://127.0.0.1:15008/api/v1/tools/convert -o report.docx

# 扫描件转 Markdown
curl -f -F "file=@scan.pdf" -F "target=md" -F "ocr=force" http://127.0.0.1:15008/api/v1/tools/convert -o scan.md

# 解析为 JSON
curl -F "file=@report.docx" http://127.0.0.1:15008/api/v1/documents/parse
```

<details>
<summary><strong>转换选项、合并、拆分与预览接口</strong></summary>

以下接口使用 `POST /api/v1/tools/{名称}` 和 `multipart/form-data`。除合并外，文件字段为 `file`。

| 名称 | 其他字段 | 返回值 |
|---|---|---|
| convert | `target=pdf/md/docx/pptx/xlsx`，可选 `ocr=auto/off/force`、`word=layout/flow`、`slides=layout/text` | 转换后的文件 |
| merge | 顺序重复提交 `files`，2 至 10 个 PDF | 一份 PDF |
| split | `ranges` 为 JSON 数组，如 `[{"start":1,"end":3},{"start":5,"end":5}]`，页码从 1 开始，包含首尾 | 单范围 PDF，多范围 ZIP，`combine=true` 合成一个 PDF |
| thumbnails | `start` 从 1 开始，`count` 默认 10，最多 15 | Base64 PNG 列表，X-Pages 为总页数 |
| text | `page` 从 1 开始 | 可修改区域列表，坐标以未旋转裁切框左上为原点，单位为磅。field 为 true 时可填写横线 |
| compose | `page` 从 1 开始，0 表示新空白页，`flow` 可选，为段落修改数组 | blocks 含段落及坐标，images 为排版后原页和续页的 Base64 PNG 列表 |
| preview | `page` 默认为 1，`changes` 为可选的原文修改数组 | PNG，响应头 X-Pages、X-Page-Width、X-Page-Height、X-Rotation 分别表示总页数、本页显示尺寸（磅）和原旋转角度 |
| edit | `pages` 为输出顺序的 JSON 数组，示例见下 | 编辑后的 PDF |

```sh
curl -f -F "file=@report.docx" -F "target=pdf" http://127.0.0.1:15008/api/v1/tools/convert -o report.pdf
curl -f -F "files=@first.pdf" -F "files=@second.pdf" http://127.0.0.1:15008/api/v1/tools/merge -o merged.pdf
curl -f -F "file=@report.pdf" -F 'ranges=[{"start":1,"end":1},{"start":3,"end":3}]' -F "combine=true" http://127.0.0.1:15008/api/v1/tools/split -o selected.pdf
```

</details>

<details>
<summary><strong>PDF 编辑流程、坐标系与签名参数</strong></summary>

先调用 `compose` 得到页面尺寸、预览和可编辑块。对同一份源文件，前端只保存用户的修改，预览和保存均使用同一套排版逻辑。不要将解析接口的字符串块 ID 当作编辑 ID。

`page=0` 插入 A4 空白页，`rotation` 为顺时针旋转角度，须为 90 的倍数。标注坐标和宽高用旋转后的页面占比表示，原点为左上角，字号单位为磅。每页可提交 `flow` 数组，例如 `[{"id":1,"text":"第一行\n第二行","size":12,"bold":true}]`。段落 id 取自同一原件对应页的 `compose` 响应。插入独立文本使用负 id 并传入以磅为单位的 x 和 y。旧的 `changes` 单行替换接口继续兼容，其 id 取自 `text`，同页不与 flow 混用。

签名使用 `marks` 中的 `type="signature"`。传入页面比例 `x`、`y`、`w`、`h` 和 `png`，后者是透明 PNG 的 Base64 字符串，不含 data URL 前缀，最多 500000 个字符，尺寸上限 1600 × 600。可选 `sheet` 默认为 0，1 表示本页排版生成的第一张续页。

把以下数组另存为 `pages.json`。示例取出原第 2 页，顺时针旋转 90 度，添加文字和高亮，再附加一张空白页。**数组决定全部输出页**，要保留的其他页也需写入数组。

```json
[
  {"page":2,"rotation":90,"marks":[
    {"type":"text","x":0.1,"y":0.2,"text":"已复核","color":"#235af5","size":16},
    {"type":"highlight","x":0.1,"y":0.2,"w":0.16,"h":0.04,"color":"#ffda26"}
  ]},
  {"page":0,"rotation":0,"marks":[]}
]
```

```sh
curl -f -F "file=@report.pdf" -F "page=2" http://127.0.0.1:15008/api/v1/tools/compose -o preview.json
curl -f -F "file=@report.pdf" -F "pages=<pages.json" http://127.0.0.1:15008/api/v1/tools/edit -o edited.pdf
```

</details>

<details>
<summary><strong>通用解析接口、JSON 示例与页码规则</strong></summary>

`POST /api/v1/documents/parse` 接收 `multipart/form-data`，文件字段为 `file`，单文件上限 10 MB。旧路径 `/api/v1/papers/parse` 调用同一解析器。两个路径都返回版本 3 的结果，新增 `format`，移除了 `images` 字段及 `image` 类型的内容块。

```sh
curl -F "file=@report.docx" http://127.0.0.1:15008/api/v1/documents/parse
curl -F "file=@scan.pdf" http://127.0.0.1:15008/api/v1/documents/parse
curl -F "file=@table.png" http://127.0.0.1:15008/api/v1/documents/parse
curl -F "file=@scan.pdf" -F "ocr=force" http://127.0.0.1:15008/api/v1/documents/parse
```

上传内容为“第一段”的 UTF-8 文本文件会得到如下响应。

```json
{
  "format": "txt",
  "markdown": "第一段\n",
  "pageCount": 1,
  "blocks": [
    {
      "id": "p001-b001",
      "type": "text",
      "page": 1,
      "order": 1,
      "text": "第一段",
      "bbox": null
    }
  ],
  "layoutVersion": 3
}
```

`page` 和全局阅读顺序 `order` 从 1 开始。内容块类型包括 `heading`、`text`、`table` 和 `caption`。PDF 的 `bbox` 单位为磅，扫描页从显示页面的左上角起算。直接上传图片时从原图左上角起算，单位为原图像素。其他格式的 `bbox` 为空。

| 格式 | 页码含义 | 提取内容 |
| --- | --- | --- |
| PDF | 原始页码，保留空白页 | 优先读取文字层，按页判断是否需要 OCR，按版面估算单双栏阅读顺序 |
| PNG、JPG、JPEG | 单张计 1 页 | OCR 文字、位置和规则表格，返回的 format 为 png 或 jpeg |
| DOC、DOCX | 全文计 1 页 | 正文段落、标题样式和表格 |
| XLS、XLSX | 每个工作表 1 页 | 工作表名及单元格，公式读取缓存结果，不重新计算 |
| PPT、PPTX | 每张幻灯片 1 页 | 文本框、组合形状中的文字及表格 |
| TXT、MD、Markdown | 全文计 1 页 | 返回的 format 为 txt，按空行分段，支持 UTF-8、带 BOM 的 UTF-16 和 GB18030 回退 |

PDF、Office 和图片按内容识别。TXT 请保留 `.txt` 后缀，或使用无扩展名文件并将文件部分的类型设为 `text/plain`。Office 表格按首行作为 Markdown 表头输出，复杂合并单元格和原始样式可能丢失。Office 内嵌图片不做 OCR。原文中的图注文字会保留。

</details>

<a name="configuration"></a>

## 配置

### LibreOffice 与字体

DOC/DOCX、XLS/XLSX、PPT/PPTX 转 PDF 优先使用本机 LibreOffice。可设 `SOFFICE_PATH` 指向可执行文件。自动检测项目根目录下的 `.runtime/libreoffice/program/soffice.com`、Windows 常规安装目录、Linux 的 `/usr/bin/soffice` 和 macOS 的 LibreOffice.app。LibreOffice 和系统字体独立于 JAR。缺少引擎时自动回退到文字与表格重排。引擎同时处理最多两个任务，单次限时 90 秒。可通过 `GET /api/v1/tools/status` 的 `office` 字段检查是否找到可执行文件。

使用中文内容时，请安装覆盖目标字符的字体。可将 `DOCUMENT_FONT` 设为可读的 TTF 文件完整路径，供 PDF 文字渲染使用。Office 转换还需要 LibreOffice 能访问相应的系统字体。修改环境变量后重启进程。

### OCR 模式

解析接口的可选字段 `ocr` 可在表单或查询参数中传入。未传时使用 `DOCUMENT_OCR_MODE`。工具接口 `convert` 默认请求 `auto`。服务级 `off` 始终优先。PPT 原版式直接渲染页面，跳过文字识别。

| 模式 | PDF | PNG、JPEG |
| --- | --- | --- |
| `auto` | 无有效字母、汉字或数字时识别。若图片绘制面积累计达到页面的 25%，且有效字符不足 20 个，也尝试识别。OCR 无结果时保留原文字层 | 识别 |
| `force` | 跳过文字层，逐页识别有内容的页面，适用于文字层乱码或部分扫描的页面 | 识别 |
| `off` | 仅读取文字层 | 返回 415 |

### 环境变量

| 环境变量 | 默认值 | 用途 |
|---|---|---|
| `PORT` | JAR 15003，脚本 15008 | HTTP 端口 |
| `SOFFICE_PATH` | 自动检测 | LibreOffice 可执行文件的路径 |
| `DOCUMENT_FONT` | 自动匹配 | PDF 输出使用的本地 TTF 字体 |
| `DOCUMENT_OCR_MODE` | `auto` | 可选 `auto`、`force`、`off` |
| `DOCUMENT_OCR_DPI` | 150 | PDF 扫描页渲染分辨率，范围 72 至 300 |
| `DOCUMENT_OCR_MAX_EDGE` | 2200 | 识别输入最长边的像素上限，范围 640 至 4096 |
| `DOCUMENT_OCR_MIN_TEXT_CHARS` | 20 | 图片占比较高时触发自动识别的字符数阈值，范围 1 至 500 |
| `DOCUMENT_OCR_UPSCALE` | `true` | 尺寸允许时对密集小字尝试放大两倍再次识别 |
| `PPOCR_BENCH_THREADS` | 启动脚本设为 4 | 原生推理线程数，直接运行 JAR 且未设置时由引擎选择 |

<details>
<summary><strong>OCR 资源、运行限制与第三方许可</strong></summary>

OCR 首次使用时加载 PP-OCRv6 Small，SDK 需要可写临时目录和加载本地动态库的权限。模型临时副本在加载后清理。上传图片和 PDF 渲染页在内存中处理。每个进程串行执行 OCR，等待单页处理槽位超过 10 秒或引擎不可用时返回 503。直接上传图片最多 5000 万像素，单边最多 32768 像素。部署时请为原生库留出堆外内存。复杂表格、图标、手写字和相似字形仍需人工校对。

[RapidOCRLite Java 5.0.0a18](https://github.com/RapidAI/RapidOCRLite/releases/tag/v5.0.0a18) 为预发布版本，已将原始 JAR 和本地 Maven 描述文件放在 `vendor/maven`。模型使用 [RapidAI 发布的 PP-OCRv6 Small ONNX 文件](https://www.modelscope.cn/models/RapidAI/RapidOCR/files?Revision=v3.10.0)。随包授权文件见 [RapidOCR](src/main/resources/META-INF/rapid-license.txt) 和 [PaddleOCR](src/main/resources/META-INF/paddle-license.txt)。

</details>

<a name="architecture"></a>

## 代码结构

后端使用 Spring Boot 3.3.5、PDFBox 3.0.3、Apache POI 5.5.1 和 RapidOCRLite。版本和依赖以 [pom.xml](pom.xml) 为准。

```text
src/main/
├─ java/com/torchv/documentintelligence/
│  ├─ api/                   HTTP 入参、响应和异常映射
│  ├─ config/                OCR 配置与取值校验
│  ├─ domain/                内容块、Markdown 与输出限制
│  ├─ infrastructure/
│  │  ├─ DocumentParser.java 文件类型识别和解析分发
│  │  ├─ office/             Word、Excel、PPT 读取
│  │  ├─ pdf/                文字层、阅读顺序、版面和表格推断
│  │  └─ ocr/                图像预处理、模型加载与识别
│  └─ tools/                 格式导出、PDF 预览与编辑
└─ resources/
   ├─ application.yml        端口、上传限制、OCR 默认配置
   ├─ ocr/                   ONNX 模型和识别字典
   ├─ META-INF/              第三方许可文件
   └─ static/                浏览器工作台
vendor/maven/                本地 OCR SDK 仓库
```

<details>
<summary><strong>解析、转换与编辑的处理流程</strong></summary>

- **解析。** `DocumentParserController` 接收文件，`DocumentParser` 根据文件内容和文本后缀选择解析器。PDF 按页决定是否调用 `OcrService`，各格式最后通过 `DocumentBuilder` 生成 `ParsedDocument`。

- **转换。** `ToolsController` 选择输出路径。`WordExport` 重建可编辑段落，`DocumentExports` 处理表格和幻灯片等输出。`OfficePdf` 为每次调用创建独立的临时目录和用户配置，`TextPdf` 负责文本排版。

- **编辑。** `PdfTextEditor` 定位原生文字，`PdfFlow` 同时为预览与导出计算行距、位置和续页。`PdfPages` 处理页面顺序、旋转和标注。签名使用透明 PNG，按页面相对位置绘制。

- **前端。** [index.html](src/main/resources/static/index.html) 按顺序加载脚本。`ui.js` 集中维护格式、图标和共用控件，`app.js` 管理文件、请求、导航和记录。`convert.js` 处理输出选项，`pages.js` 处理缩略图与选页，`editor.js` 管理页面和标注，`flow.js` 处理正文排版，`signature.js` 处理签名画布与拖动。`style.css` 管理基础布局，`editor.css` 管理编辑器和签名样式。

</details>

<a name="faq"></a>

## 常见问题

| 现象 | 检查方法 |
|---|---|
| 网页打不开或显示服务未连接 | 查看启动日志中的实际端口，确认健康检查成功。使用 HTTP 地址访问，避免直接双击 HTML |
| Office 转 PDF 的分页或样式变化 | 查看 `/api/v1/tools/status` 的 `office` 字段。缺少引擎时会使用基础排版。安装原文档字体，确认 `SOFFICE_PATH` 指向可执行文件并重启 |
| 扫描件导出为空或出现乱码 | 选择强制 OCR，确认服务配置允许识别，并检查临时目录权限和可用内存。需要修改扫描件正文时可导出 Word 后编辑 |
| PDF 转 Word 后换行有变化 | 核对纸张尺寸和已安装字体。优先保留分页时选「保留原分页」，需要连续增删时选「连续编辑」 |
| 签名无法保存到原续页 | 修改正文可能改变续页数量。先撤销导致续页消失的修改，或移除失去位置的签名后重新放置 |
| 请求返回 400、413 或 415 | 检查文件内容、加密状态、大小、扩展名和表单字段。通用解析接口对不支持的类型返回 415，工具接口的无效参数通常返回 400 |
| 请求返回 503 | OCR 或 Office 引擎繁忙或不可用。减少并发，检查原生库和引擎启动日志后重试 |

### 容量与部署边界

- 单次 multipart 请求上限为 101 MB，单个文件上限为 10 MB。解析结果最多 10 万个内容块，Markdown 长度约 1600 万个字符。
- PDF 转 Excel 最多接受 500 页，转 PPT 最多接受 300 页。拆分最多 1000 个范围。较大的文档可先分段再转换。
- 服务面向可信的本地环境，未内置登录或权限管理。跨机器部署时，文件会发送到实际运行服务的主机。部署者需自行配置访问控制、传输保护、进程隔离和资源限制，并相应调整页面上的本机处理提示。
- 处理记录只存在当前浏览器标签页。Office 转换和模型加载会使用服务器临时目录，任务结束或加载完成后程序尝试清理。已下载的文件仍由用户管理。

<a name="license"></a>

## 开源协议

PaperKit 的原创代码和文档采用 [MIT License](LICENSE)，版权归 23kaka6 所有。允许使用、修改、分发和商用。分发软件副本或其中的实质性部分时，请保留版权声明和许可声明。

第三方依赖、模型和字典各自遵循原有许可。随附声明见 [RapidOCR](src/main/resources/META-INF/rapid-license.txt) 和 [PaddleOCR](src/main/resources/META-INF/paddle-license.txt)。

---

<p align="center"><a href="#quick-start">返回快速启动</a> · <a href="#api">查看接口</a></p>
