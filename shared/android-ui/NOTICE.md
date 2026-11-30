# Android UI 许可与来源

本目录原创 Java、构建文件、主题与文档沿用简系列已确认的 Apache-2.0 决定。完整许可为 `LICENSE.txt`，同时打包至 `src/main/assets/licenses/jian-ui/Apache-2.0.txt`。

## Lucide 矢量资源

- 上游：<https://lucide.dev/>，<https://github.com/lucide-icons/lucide>。
- 版本依据：迁入基线的 `../../apps/简应用/制作文件/common/src/main/java/cn/jianapp/AppIcons.java` 标注 Lucide 0.468.0。
- 本地来源：`../../apps/简应用/制作文件/app/src/main/res/drawable/ic_ui_*.xml`，56 个图标。复制时仅文件名改为 `jian_ui_ic_*.xml`；文件内容保持逐字节相同。保留 24dp / 24×24 viewport / 1.8 stroke / round cap / round join。
- 原许可全文逐字节复制自 `../../apps/简应用/制作文件/common/src/main/assets/licenses/lucide/LICENSE.txt`，打包路径 `licenses/jian-ui/lucide/LICENSE.txt`。
- 原文包括 Lucide Contributors 的 ISC 声明及 Cole Bemis / Feather (MIT) 来源说明；不得用项目 Apache-2.0 覆盖这些声明。
- 本轮验证的是与本地基线的一致性，未逐个重新确认本地 key 与上游原始 SVG 名称/提交的对应关系，不据此声称完成上游来源的独立审计。

2026-11-28浅色蓝白改造额外引入4个官方图标，全部来自固定tag `0.468.0`，原始SVG及同tag LICENSE保存在 `third-party/lucide-0.468.0/`：

| 本地key | 官方SVG | 原始SHA256 |
|---|---|---|
| home | [house.svg](https://raw.githubusercontent.com/lucide-icons/lucide/0.468.0/icons/house.svg) | 1d3bb0587b8ffbe5e59de3436f880785c3eec7911bd06aabd7932195448b120b |
| bookmark | [bookmark.svg](https://raw.githubusercontent.com/lucide-icons/lucide/0.468.0/icons/bookmark.svg) | ffd4af03f3aa7a2a83a5a0e3ad406308f11a5ca8948cbda7edf2ee7183a04c3a |
| tabs | [panels-top-left.svg](https://raw.githubusercontent.com/lucide-icons/lucide/0.468.0/icons/panels-top-left.svg) | 321a2a5500f2b814a2e62eb73c4b01dc65c7334fe2e6f7d77517239383e26bb1 |
| globe | [globe.svg](https://raw.githubusercontent.com/lucide-icons/lucide/0.468.0/icons/globe.svg) | 82c6b8fa0b8e8d775ec9becd86f74a4e50bff7bee4c81f7362de45348504f14d |

`tools/Convert-LucideSubset.ps1`将path原样传入，将circle/rounded-rect等价转换为path；统一为旧组件1.8描边（官方SVG为2），显式记录此适配。共60个向量，新增资源同时供JianIcons/AppIcons使用，不以不相符的图标别名代替。新SVG的ISC许可证内容与原先打包文本一致，保留原打包许可，不增加整个Lucide库。

库不拉取 Lucide npm 包，不运行 SVG 解析，也不增加字体或网络依赖。下游应用发布时应保留许可 assets，并在自身“开源组件与许可”页面提供查看入口；库不注册 Activity 或自动创建业务入口。
