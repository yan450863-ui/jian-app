# 简系列 Android UI

纯 Android 框架 View 与本地矢量资源。当前实现为已批准的浅色 Clean Blue，复用既有Lucide与原生View架构。namespace `cn.jianui`；Java 17；minSdk 26；compileSdk 35。没有运行时第三方依赖、权限、组件注册、网络访问或持久状态。

当前token、新增样式API、尺寸和4个补充图标见 [蓝白公共接口](../../docs/设计/蓝白UI-v1/F-公共接口冻结.md)。旧常量/方法签名保留，颜色改为新语义值；无深色、values-night或主题开关。`JianUiTheme`和宿主`AppTheme`共用资源，普通Button去默认高程/状态动画；窗口避让策略不因换色而改变。

统一规范与使用示例见 [界面规范](../../docs/界面规范.md)，交付与检查记录见 [F-交付](../../docs/协作/F-交付.md)。这是整个简系列项目内部 library，不提供独立启动入口。

## 接入

根工程 `apps/简应用/制作文件/settings.gradle` 由总指挥加入：

```groovy
include ':android-ui'
project(':android-ui').projectDir = file('../../../shared/android-ui')
```

调用端使用 `implementation project(':android-ui')`。独立原生 Activity 可使用 `android:theme="@style/JianUiTheme"`。已有主题不必替换；不要在 AppCompatActivity 上直接使用平台主题。

不依赖宿主 `common`，不引用 `cn.jianapp`，不导入宿主所有资源或帮助 Activity。`JianUi` / `JianIcons` 可被浏览器及功能模块独立使用。

## API 1.0

所有创建/修改 View 的调用均在主线程执行；回调是 `Runnable`，由调用端管理 Activity 生命周期和业务行为。组件不存储全局 Context。输入、焦点、滚动、任务等恢复由调用端管理，需要时显式为控件分配稳定 ID。

文本按钮、列表和状态卡片标题必须有非空白文字，图标按钮必须有非空白描述，避免出现无名称操作节点。

| API | 返回 / 约定 |
|---|---|
| `JianUi.root(Activity)` | 纵向纸白根容器；管理系统栏/键盘；不 setContentView、不加入滚动容器 |
| `JianUi.page(Activity, title, onBack, View... actions)` | setContentView，返回有边距的可滚动内容区；onBack 可为空 |
| `JianUi.toolbar(Context, title, onBack, View... actions)` | 独立标题栏；onBack 为空时不显示返回；动作最好不超过两个 |
| `JianUi.content(Context)` | 16 / 12 / 16 / 28dp 边距的纵向内容容器 |
| `JianUi.window(Activity)` | 纸白系统栏与浅底深字，设置 adjustResize |
| `JianUi.text(Context, text, sizeSp)` / `title` / `subtitle` | TextView；普通文字 / 标题 / 次说明 |
| `JianUi.section(Context, parent, title, detail)` | 添加分节标题与可选说明 |
| `JianUi.input(Context, hint)` | EditText；调用端配置 inputType、imeOptions、标签和校验 |
| `JianUi.button` / `primary` / `compact` / `headerAction` `(Context, label, action)` | TextView，按钮无障碍语义；action 必须非空；热区至少 48dp |
| `JianUi.styleButton(Context, TextView, primary)` | 普通/选中/禁用状态样式，不设置业务点击事件 |
| `JianUi.card(Context)` / `groupCard(Context)` | 白底20dp圆角卡片 / 浅蓝24dp分组卡；内边距16dp |
| `JianUi.listRow(Context, iconKey, title, detail, action)` | action 为空为静态信息，否则整行单个操作目标；iconKey / detail 可为空 |
| `JianUi.status(Context, text)` | 浅青状态 TextView，支持礼貌播报更新 |
| `JianUi.emptyState(Context, iconKey, title, detail, actionLabel, action)` | 空态卡片；可省略图标和说明；actionLabel 与 action 同时提供或同时省略 |
| `JianUi.errorState(Context, title, detail, actionLabel, action)` | 使用 info 图标的错误卡片；动作规则同上 |
| `JianUi.error(Activity, title, message)` | 平台确认对话框“知道了”；需要重试等动作时调用端自行创建 |
| `JianUi.add(Context, parent, view, topGapDp)` | 宽 MATCH_PARENT、高 WRAP_CONTENT 的纵向插入 |
| `JianUi.row(Context, parent, View... views)` | 添加等宽操作行；实际宽度 <350dp 且 fontScale >1.15，或不足以容纳每个可见按钮的 48dp 宽度和间距时纵排 |
| `JianUi.leadingIcon(Context, parent, key)` | 添加卡片顶部图标并返回 ImageView |
| `JianUi.shape(Context, color, radiusDp, border)` / `dp(Context, value)` | 公共样式基础；border=0 表示无描边 |
| `JianIcons.resource(key)` | `cn.jianui.R.drawable` ID；未知或 null 回退 file |
| `JianIcons.drawable(Context, key, color)` | 独立可着色 Drawable，默认边界 24dp |
| `JianIcons.image(Context, key, color, sizeDp)` | 装饰 ImageView，默认从无障碍树隐藏；尺寸必须为正 |
| `JianIcons.button(Context, key, description, [color,] action)` | 48dp ImageButton；中文描述与回调必须提供；含禁用 tint |

旧版颜色名 `WHITE` 实为墨色、`BLUE` 实为墨青，因此公共常量使用 `TEXT`、`ACCENT` 等语义名称，不沿用误导命名。完整颜色/尺寸表见界面规范。

API 35+ `root` 会关闭系统 decor 自动避让，并消费它已处理的系统栏/键盘 insets。内容容器不能再重复应用同一套 insets。若需要全屏媒体或已有自定义 insets 流程，使用自身根容器和 `toolbar` / 单个组件组合。

图标 key（与本地基线一致）：

```text
back more help add close undo redo bold italic heading list ordered_list task
quote code table link search outline chevron_down chevron_right check save
folder file copy print source preview previous next pdf video download package
player refresh share info settings play pause rewind forward rotate expand
ratio volume modules trash clock keyboard edit image check_circle lock
home bookmark tabs globe
```

`next` / `previous` 为媒体跳曲，`forward` / `rewind` 为媒体快进快退。浏览器历史前进请用 `chevron_right` 并描述“前进”，不要误用快进图标。

`back` 与 `chevron_right` 通过 Drawable 自动镜像适配 RTL，不修改原始图标 XML 内容。

## 验证与许可

Gradle 构建、模拟器和真机由总指挥排队验证，本组不启动 Gradle / 模拟器。静态与独立资源/Java 编译检查以交付报告为准，不替代 Android 运行时、TalkBack 或视觉验收。

可重跑的独立检查（输出仅到本模块 `work/verification/`）：

```powershell
./verify-local.ps1 -SdkRoot 'J:/tools/sdk' -JdkRoot 'J:/tools/jdk/jdk-17.0.20.1+1'
```

`examples/UiExampleActivity.java` 包含可编译的按钮、列表、空态和错误态示例，不打进 library，不注册 Activity；需要集中截图时可由总指挥复制至测试应用。

原创代码 Apache-2.0，Lucide 矢量保留 ISC，见 [NOTICE](NOTICE.md)。发布前确保宿主/独立应用的许可页能打开 `licenses/jian-ui/`。

浅色对比度与Java/XML token一致性可运行 `./tools/Check-LightContrast.ps1`；结果在本模块work/blue-ui-verification/contrast.csv。编译和计算不能替代控件实际pressed/focus、TalkBack、IME与截图验证。
