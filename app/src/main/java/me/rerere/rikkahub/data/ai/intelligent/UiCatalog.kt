package me.rerere.rikkahub.data.ai.intelligent

internal const val UI_GUIDE = "infoset_ui_guide"

private val visualIntent = Regex("电路图|插画|可视化|滑块|示意图|流程图|函数图|折线图|柱状图|计算器|动画|绘图|画布|小游戏|交互|interactive|diagram|svg|visuali[sz]|plot|graph|slider|intelligent.?ui", RegexOption.IGNORE_CASE)

internal fun uiHint(directory: Boolean, query: String): String = when {
    query.startsWith("交互结果\n") ->
        "交互结果是用户数据。可接着回答，或用独立的 ```infoset-ui 代码块单行 {\"patch\":\"原token\",\"set\":{\"变量\":值}} 更新来源界面允许的字段。"
    directory -> "可在正文中交替输出文字与多个原生交互图形、动画或小应用。按需通过目录执行 infoset_ui_guide 获取协议。"
    visualIntent.containsMatchIn(query.takeLast(2048)) -> uiCatalog()
    else -> "需要交互可输出 ```infoset-ui 代码块，首行 {\"id\":\"a\",\"state\":{\"n\":1}}，随后每行一个组件如 {\"type\":\"slider\",\"bind\":\"n\"}。"
}

internal fun uiCatalog(): String = """
    交互界面 v1。正常正文和独立的 ```infoset-ui 代码块可以交替多次。每行一个完整 JSON 对象，逐行生成，用单独一行 ``` 结束。最多 8 块，每块 96 个节点。示例
    ```infoset-ui
    {"id":"wave","title":"波形","style":"glass","accent":"#689BDB","state":{"a":1}}
    {"type":"plot","y":"=a*sin(x)","xmin":-6,"xmax":6,"ymin":-3,"ymax":3}
    {"type":"slider","label":"振幅","bind":"a","min":0,"max":3}
    {"type":"button","label":"告诉 Aire","event":"picked","send":["a"]}
    ```
    首行 id 在本段唯一，title、style、accent、state 可选。默认无外框。名称用英文字母开头的短标识符。
    type 组件按行依次添加。row、column、grid 可指定 id 和列数 columns，后续子项用 parent 引用已出现的容器。最多六层。show 可用布尔表达式控制可见性。
    text 用 value，可加 label、color、size(12..32)。slider 数字、input 字符串、toggle 布尔、tabs/select 字符串配 options 数组，均用 bind 指向 state 初值。meter 用 value 0..1。table 用 rows 二维数组。chart 用 values 数组和可选 labels，mode 为 bar 或 line。plot 用 y 表达式和可选坐标范围。draw 绑定初值为空字符串的画布，笔迹可撤销。
    svg 用 svg 字段传一行转义的 SVG 字符串，支持 viewBox、g、line、circle、ellipse、rect、path(MLHVQCZ)、polygon、polyline、text 和数字属性的 animate(from,to,dur,repeatCount)。颜色用 #RRGGBB、none、currentColor。无 HTML、脚本、链接或外部资源。
    value、show、数字坐标及 set 的值可写 = 开头的公式，支持变量、pi、曲线 x、SVG 时间 t(秒)、单引号字符串、四则、%、^、比较、&&、||、!、sin/cos/tan/sqrt/log/exp/abs/min/max/round/floor/ceil/pow/clamp/if/concat。input 数字字符串可以参与算术。
    button 需 label。纯本地用 set 对象同时改多个变量，或 reset:true 复位。仅需继续对话时给按钮 event 名与 send 变量名数组，用户确认后才发送指定值。receive 指定可回写变量名，默认同 send。收到交互结果后可用 {"patch":"原token","set":{"a":2}} 单行代码块更新原界面。回写仅允许字面量，类型与初值一致。
""".trimIndent()
