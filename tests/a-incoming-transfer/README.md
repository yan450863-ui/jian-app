# 外部文件“复制到 / 移动到”定向验证

2026-12-08 增量在[1.7.8 修改记录](../../docs/协作/F-简应用1.7.8-外部文件移动与直接播放.md)。新增单文档读写/删除授权、无父目录的真实 Provider 移动断言，保留原有树授权用例。固定 API35/x86_64 设备已通过 34 项（含公共文件分支），`-e ui single` 通过真实单文件选择授权、选择目标及独立源/目标字节检查 8 项。证据在 `work/host-1.7.8-external-files/`。下列原生移动唯一方案及 15 项测试等内容为 2026-11-28 历史阶段，现行已支持校验复制后删除，当前 20 项生产编排检查通过。

2026-11-28。生产仅 IncomingFileActivity 与4个小helper；不改核心协议、默认打开路由、播放器或公共组件。root独占Gradle/ADB/设备。A未使用开发/非视觉子代理。

## 最终行为

- **复制到**：系统选择目标文件夹，createDocument创建带唯一后缀的新文档；读空检查、append写模式不请求截断、URI/documentId/canonical URI/regular FD身份防同源；完整写入并关闭（regular FD sync），重新读目标核长度/SHA。原文件从不删除。允许pipe流复制；不能安全写入/校验的Provider明确失败。
- **移动到**：先检查源Document支持FLAG_SUPPORTS_MOVE。用户明确选原文件的直接父文件夹，实际READ|WRITE tree授权，枚举children精确docID确认后，使用新tree-scoped source URI；再选同Provider的不同目标目录，核目录/create能力与tree授权。仅调用一次官方DocumentsContract.moveDocument。
- 原生移动返回后，检查返回authority/document身份、目标直接子项、旧父目录已无原ID，再查询返回目标名称；确认后才显示移动完成。异常/核验失败显示不确定、无自动重试，当前页移动按钮禁用；配置恢复仍提示检查两边。
- 不支持移动、opaque来源、父目录无法验证、跨Provider或授权不足：执行前提示不可移动，用户只能明确点“改用复制到”才转复制；不自动复制冒充移动。
- 通用copy-delete方案已撤销：生产中没有deleteSource/ContentResolver.delete/DocumentsContract.deleteDocument调用。哈希重读无法为通用Provider提供条件删除保证，因此不采用该路径。
- 复制失败/取消不删目标（不能自动证明provider返回目标永远属于本run），显示实际/请求目标文件名和查看位置；可能保留空文件/partial。移动提交前取消有效，提交后不伪报取消，等待provider结果。

## 本地验证

```powershell
.\tests\a-incoming-transfer\verify.ps1
```

结果：15项真实生产纯Java复制/原生移动编排测试通过；SDK35五份生产源码及设备Provider/runner源码编译通过。证据在 `work/A-incoming-transfer/`。

纯Java覆盖copy关闭后校验、写失败、close失败、损坏目标、长度不符、同源、复制前/中/校验取消；原生move一次调用、前置拒绝、提交前取消、异常不重试、返回未确认、提交后不假取消。测试注入的是stream/operation，不证明Android权限或真实Provider。

之前16项copy-delete试验结果不属于最终方案，已被此15项官方移动编排取代；旧日志不可引用为最终删源保证。

## root设备接线

app androidTest sourceSet增加：

```groovy
rootProject.file('../../../tests/a-incoming-transfer/device')
```

将 `device/manifest-fragment.xml` 合入app测试清单（非生产主清单）：真实test APK独立UID的DocumentsProvider、同test进程GrantActivity、IncomingTransferDeviceRunner。

root构建 `:app:assembleDebug :app:assembleDebugAndroidTest --offline` 并按原签名安装。明确测试设备serial，不自动选用户真机：

```text
adb -P 5038 -s <TEST_SERIAL> shell am instrument -w -r cn.jianapp.offline.test/cn.jianapp.IncomingTransferDeviceRunner
```

每次生成a+UUID的synthetic fixture子目录，fixture Activity只给同签名host该run树授权；runner校验fixture UID不同于host。不mock权限、不反射修改生产registry，不访问用户文件。finally由fixture自身清理本run目录，Provider正式deleteDocument入口始终拒绝，以证明生产不需要该接口。

设备case：正常复制与真实字节、官方moveDocument成功及原父缺失、只读源拒绝、目标写失败、复制取消、Provider返回同document ID别名保护、同父目录移动拒绝、原生移动提交前取消。root已执行该helper suite，证据 `work/UI-clean-blue/incoming-transfer-01.txt`，16PASS/0FAIL/SUCCESS/RESULT_OK，A只读核对通过。只证明helper真实Android路径，不替代手机UI点树/跨云盘/进程中断交互验收。

## 真实Incoming界面手工模式

只需重包androidTest，沿用已接sourceSet/manifest，生产不重改。fixture root已真实映射到合成目录并支持DocumentsUI根projection、LOCAL_ONLY；系统侧栏应显示 **A Incoming fixtures**。

每个模式使用独立夹具。人工选择窗口默认180秒，可在 `-e ui` 模式传入 `-e manualTimeoutSeconds 600`。允许范围为1到600秒，参数只控制 `MANUAL_UI` 发出后的人工操作窗口。

```text
adb -P 5038 -s <TEST_SERIAL> shell am instrument -w -r -e ui copy cn.jianapp.offline.test/cn.jianapp.IncomingTransferDeviceRunner
adb -P 5038 -s <TEST_SERIAL> shell am instrument -w -r -e ui move -e manualTimeoutSeconds 600 cn.jianapp.offline.test/cn.jianapp.IncomingTransferDeviceRunner
adb -P 5038 -s <TEST_SERIAL> shell am instrument -w -r -e ui unsupported cn.jianapp.offline.test/cn.jianapp.IncomingTransferDeviceRunner
```

fixture Activity从真实独立UID打开exported Incoming，仅授予该文件裸document URI的READ。runner先断言src/dst tree没有READ|WRITE预授权，**不会注入onActivityResult或自动设置目标树**。sourceFolder/targetFolder权限必须来自本次真实系统Picker选择。

状态流首条 `MANUAL_UI <设备绝对路径>` 公布本轮 `ui-current.xml`，上一级目录名就是 `<run>`。runner每500毫秒读取当前窗口，内容或窗口变化时才原子更新文件。每次界面切换后用 `adb pull <设备绝对路径> <本地目标文件>` 取最新坐标。XML 根记录 `windowId`、`package`、`available`，节点记录 `text`、`content-desc`、`enabled`、`clickable` 和 `bounds`。看到 `available="false"` 时，等新窗口的快照再取坐标。

1. `copy`：在Incoming点“复制到”；系统DocumentsUI侧栏选A Incoming fixtures → 本轮 `<run>` → `dst` → “使用此文件夹”并允许。预期Incoming显示“复制完成，原文件保持不变。”；runner核原source仍在、dst恰一文件且字节一致。
2. `move`：点“移动到”→确认“选择原文件夹”；Picker选择同根 `<run>/src` 并允许；第二次Picker选择 `<run>/dst` 并允许。预期“移动完成，已确认文件位于目标文件夹…”；runner核源membership消失、dst恰一文件且字节一致。
3. `unsupported`：只读源页面点“移动到”；观察“移动不可用”提示，**不要点击改用复制到**。runner核源保留、dst为空，证明不支持时没有静默移动/复制。

每个模式都记录UI_TEXT与独立文件核验，结束会关闭该Incoming并清本run；不得操作其他目录。若系统根不显示/无法进入，保存设备事实而不是注入Picker结果冒充成功。root可另外观察蓝白、disabled动作、失败残留名称和返回语义；截图仅走视觉子代理。G已只读核生产hash无新确证阻断，手工UI结果仍单独记证据。

094045候选实测中，`copy` 经真实系统 Picker 后得到8项通过，`unsupported` 得到7项通过。两轮均为 RESULT_OK。设备日志见 `work/UI-clean-blue/release-incoming-ui-copy.txt` 和 `release-incoming-ui-unsupported.txt`。

`move` 完整界面流程仍待通过。夹具运行 `a8503e2240dff4315b85502de12e2deca` 显示移动完成，源目录已无原成员，随后在「本轮 `dst` 恰有一项且字节一致」的合并断言处失败。点击记录保存了节点标签和坐标，缺少授予应用的实际目标树 URI。该轮也缺少独立的条目数、长度与 SHA-256。因此无法判定是目标目录、条目数量还是读取及内容问题。随后诊断轮 `a31f8674ffe20406ca270c310baa443d8` 超时，最后的无障碍快照停在 `dst` 的「使用此文件夹」页面，操作记录没有此次目标的「允许」确认。该轮没有 `TARGET_INSPECT` 结果。证据见 `work/UI-clean-blue/release-incoming-ui-move-inspect-fail.txt`、`release-incoming-ui-move.txt`、`incoming-ui-actions.txt` 和 `incoming-move-live.xml`。

`manualTimeoutSeconds` 增量已通过 SDK 35 定向编译和15项本地测试。094045保留移动界面完整验收未通过的限制。
