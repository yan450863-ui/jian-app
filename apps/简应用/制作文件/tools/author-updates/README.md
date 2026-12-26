# 个人模块作者更新工具

在本目录使用 Node.js 22.15 或更高版本运行以下命令，无需安装第三方依赖。简应用 1.9.3 起支持订阅带作者签名的个人模块。

## 生成作者密钥

先在源码目录外建立专用文件夹（例如 D:\作者密钥），用来保存私钥。私钥只用于离线打包，不能上传到网站或代码仓库。

```powershell
node publish.mjs keygen D:\作者密钥\wordcount.pem
```

工具会生成 RSA 3072 位私钥。首次导入模块后，用户应通过其他可信渠道核对应用显示的公钥 SHA-256 指纹。

## 打包并生成更新清单

下面用随附的示例目录打包。请把 author.example 替换为自己的 HTTPS 域名。源码、输出目录和私钥应分开存放。清单放在源码目录的 `manifest.json`。模块需要使用 `schema` 3，并声明 `id`、`name`、`version`、`dataVersion`、`entry`、`files`、`pages`、`capabilities` 和 `domains`。当前支持离线运行和可选的 `storage` 能力。

```powershell
node publish.mjs pack .\example D:\作者密钥\wordcount.pem https://author.example/jian/latest.json .\work\out
```

输出目录会得到一个 `.jianapp` 包和 `latest.json`。清单和资源会签名，更新清单会再次签名。发布时把两个文件放在同一个 HTTPS 目录，应用要求直连成功并拒绝重定向。

文件名使用以下约定

- 模块包为 `<id>-v<version>.jianapp`
- 更新清单为清单网址的文件名，例如 `latest.json`

## 发布更新

每次更新都要递增 `version`。应用会核对模块 ID、版本号、文件大小、SHA-256、作者公钥和本地已安装包的摘要。作者公钥或发布地址变化时，更新会被拒绝并保留原版本。

## 示例

```powershell
node example-build.mjs https://author.example/jian/latest.json .\work\author-example
```

示例工具会生成 v1 和 v2，可用来检查打包结果。若要在手机上验证更新，请先换成自己可用的公网 HTTPS 地址，上传生成的文件，再导入 v1 并订阅。示例不会保存私钥，也不会访问网络。

## 安全边界

- 私钥只能留在作者自己的安全环境。
- 更新地址必须使用公开 HTTPS，应用会拒绝本地地址、重定向和不受支持的地址格式。
- 订阅需要用户确认，下载和安装分开确认。
- 订阅前请核对公钥指纹。服务器可以看到更新清单请求。
