# 智能题库 · Smart Quiz Bank

一个可以自己导入题库的安卓刷题 App：**原生 WebView 壳（Java） + 单文件 HTML 单页应用**。所有数据都存在手机本地（IndexedDB），不依赖任何后端；AI 出题功能可选，用自己的 API Key 直连大模型接口。

[![License: MIT](https://img.shields.io/badge/License-MIT-yellow.svg)](LICENSE)

---

## 功能

- **多题库**：新建、切换、重命名、删除；每个题库各自独立记录进度
- **四种练习模式**：顺序练习 / 随机练习 / 只看未做 / 题库速览（显示全部题目和答案，适合背题）
- **按题型复习**：错题、单选、多选、填空、判断、我的收藏、难题（错 ≥3 次）、犹豫题
- **模拟考试**：从当前题库随机抽题，可选 20 / 50 / 100 / 自定义题量及考试时长，倒计时、交卷自动判分、保存最近成绩
- **导入题库**：选择 `.json` 文件 / 粘贴 JSON / 一键复制 JSON 模板；支持追加到当前题库或替换当前题库；支持导出当前题库
- **AI 文档转题目**：把复习资料粘贴进去，调用 OpenAI 兼容接口（默认 DeepSeek `https://api.deepseek.com` / `deepseek-chat`，接口地址和模型可改）生成单选 / 多选 / 填空 / 判断题，返回 JSON 直接入库；单次最多 100 题
- **学习数据**：题目总数、已练习、正确率、错题数，以及近 7 天做题量、各题型正确率、高频错题 TOP5
- **其它**：深色模式（可手动切换）、自动下一题、选项乱序、跨标签页同步等

### Android 壳负责的事

| 能力 | 实现 |
| --- | --- |
| 页面承载 | `WebViewAssetLoader` 把 `assets/` 挂在 `https://appassets.androidplatform.net/` 下，页面获得真实 https origin，`localStorage` / `indexedDB` 正常工作（`file://` 下 IndexedDB 会被 Chromium 拒绝） |
| WebSettings | JavaScript、DOM Storage、Database、FileAccess 全部开启；`setTextZoom(100)` 规避 MIUI / HyperOS 字体缩放导致布局错乱 |
| 软键盘 | Manifest `windowSoftInputMode="adjustResize"` + 主题 `windowOptOutEdgeToEdgeEnforcement` + `setDecorFitsSystemWindows(true)`，键盘弹出时整体上推 WebView，不遮挡填空输入 |
| 物理返回键 | 注入页面脚本 `window.__handleAppBack()`：关闭弹层 → 回到首页 Tab → 首页再按一次才退出；Android 13+ 用 `OnBackInvokedDispatcher`，旧系统回退 `onBackPressed` |
| 深色模式状态栏 | 注入脚本用 `MutationObserver` 监听 `<html data-theme>`，通过 `@JavascriptInterface` 桥 `Android.onTheme()`，原生同步状态栏 / 导航栏背景和图标明暗 |
| 文件选择 | `onShowFileChooser` 支持页面 `<input type="file">`（导入 `.json` 题库） |

> 注入脚本由 `MainActivity` 在 `onPageFinished` 时注入，**不改动** HTML 原件。

---

## 仓库结构

```
smart-quiz-bank/
├── README.md
├── LICENSE                        MIT
├── apk/
│   └── 智能题库-v1.2.apk          可直接安装（debug 签名）
├── build.gradle                   AGP 8.7.3
├── settings.gradle
├── gradle.properties
└── app/
    ├── build.gradle               版本 1.2（versionCode 3），minSdk 24 / targetSdk 35
    └── src/main/
        ├── AndroidManifest.xml
        ├── assets/index.html      单文件单页应用（HTML + CSS + 原生 JS，数据层 IndexedDB "QuizBankPro"）
        ├── java/com/quizbank/app/MainActivity.java   WebView 壳（约 330 行）
        └── res/                   图标、主题、颜色、字符串
```

---

## 构建

环境要求：

- JDK 17
- Android SDK：Platform 35、Build-Tools 35（`compileSdk 35`，`minSdk 24`）
- Gradle 8.9+（仓库未带 wrapper，`gradle` 用系统安装的即可；AGP 8.7.3 首次构建需联网拉依赖）

```bash
export JAVA_HOME=/path/to/jdk17
export ANDROID_HOME=/path/to/android-sdk
export PATH=$JAVA_HOME/bin:$PATH

# 在仓库根目录
gradle assembleDebug
# 产物：app/build/outputs/apk/debug/app-debug.apk
```

没有 `local.properties` 时 Gradle 读 `ANDROID_HOME`；也可以新建 `local.properties` 写一行 `sdk.dir=/path/to/android-sdk`（该文件已被 `.gitignore` 忽略）。

> 仓库 `apk/智能题库-v1.2.apk` 是上传时的原包（debug 签名，可直接侧载安装）。自己构建安装到手机时，请用 Android Studio 打开工程或配好 debug keystore 后构建。

---

## 题库 JSON 格式

App 内的「导入题库 → 复制 JSON 导入模板」给出了最小示例，解析逻辑兼容以下两种写法：

```json
{
  "选择题": [
    {
      "question": "以下哪个是私有 IP 地址？（单选）",
      "options": ["8.8.8.8", "192.168.1.1", "1.1.1.1", "114.114.114.114"],
      "answer": "B",
      "explanation": "192.168.0.0/16 属于 RFC1918 私有地址段。"
    },
    {
      "question": "下列属于传输层协议的有哪些？",
      "options": ["TCP", "UDP", "IP", "ICMP"],
      "answer": "AB",
      "explanation": "IP 属于网络层，ICMP 属于网络层协议。"
    }
  ],
  "填空题": [
    { "question": "OSI 参考模型共分为____层。", "answer": "7", "explanation": "物理层到应用层共 7 层。" }
  ],
  "判断题": [
    { "question": "ARP 协议用于根据 IP 地址解析 MAC 地址。", "answer": "正确", "explanation": "ARP 的作用就是 IP → MAC。" }
  ]
}
```

字段说明：

| 字段 | 说明 |
| --- | --- |
| `question` | 题干（必填）。可带 `【多选题】` / `【单选题】` / `【判断题】` / `【填空题】` 前缀显式指定题型；也兼容用 `<br>` 分隔题干与 A/B/C 选项的老格式 |
| `options` | 选项文本数组（有 ≥2 个选项即按选择题处理）。`answer` 可以写选项文本、字母（`"B"`、`"AB"`）或字母数组 |
| `answer` | 选择题：选项文本 / 字母 / 文本数组；判断题：`正确/错误/对/错/是/否/true/false/T/F/√/×`；填空题：任意字符串 |
| `explanation` | 解析（可选，也兼容 `explain` / `analysis` / `explanationText`） |

- 顶层既可以是 **按题型分组的对象**（键名:`单选题` / `多选题` / `判断题` / `填空题` 等，键名里的「多选题」会强制按多选处理），也可以是 **题目数组**（数组形式下题型由选项和答案自动判断）。
- 多选题判定：答案 ≥2 个、答案为数组、题干带 `【多选题】` 或分组键名为 `多选题`/`不定项选择题` 之一。
- 导出文件使用 `选择题 / 填空题 / 判断题` 分组。

---

## 使用

1. 安装 `apk/智能题库-v1.2.apk`（或在 Android Studio 里运行本工程）。
2. 打开 App → 底部「导入题库」→ 选择 JSON 文件 / 粘贴 JSON / 复制模板修改后导入。
3. 回到首页选择练习模式开始刷题；考试页可设题量与时长进行模拟考。
4. 需要 AI 出题：在「AI 文档转题目」里填自己的 API Key（默认接口 DeepSeek，可改为任意 OpenAI 兼容 `/chat/completions` 地址），粘贴资料后点「AI 生成题目」。

### 隐私说明

- 题库、答题记录、设置、API Key 全部只存在手机本地（WebView 的 IndexedDB / localStorage），没有账号体系，没有自建服务器，App 也不采集、不上报任何数据。
- 只有在你主动点「AI 生成题目」时，页面才会把你粘贴的文本发给你在设置里填写的那个接口地址（默认 `api.deepseek.com`）。
- Manifest 只声明了 `INTERNET` 权限（WebView 访问 https 页面用）。

---

## 版本记录

- **v1.2**（versionCode 3）— 当前版本。页面升级到 QuizBankPro 版 `index.html`（约 4700 行）：新增「模拟考试」Tab（题量 / 时长 / 倒计时 / 交卷判分 / 最近成绩），多题库管理、按题型复习、学习数据统计、AI 文档转题目、导出题库等；同一套 WebView 壳代码未变，重新打包。
- **v1.1** — 状态栏 / 导航栏跟随深色模式（JS 桥接 `onTheme`）；修复 Android 13+ 返回键直接退出的问题（统一为 弹层 → 首页 → 再按退出）。
- **v1.0** — 首个可安装版本：WebView 壳 + 单文件刷题页（顺序 / 随机 / 只看未做 / 速览 / 错题 / 收藏）。

## 已知限制

- 页面是单文件单页应用，所有逻辑都在 `assets/index.html` 里，首次加载需要解析一次 ~200 KB 的 HTML。
- 只适配了 Android（minSdk 24）；iOS / 桌面浏览器没有打包，但 `index.html` 本身也可直接在浏览器打开使用（`indexedDB` 可用）。
- AI 出题依赖第三方大模型接口的可用性与 JSON 输出质量，生成后请自行核对题目与答案。

## License

[MIT](LICENSE) © 2026 jntmcxkjntm