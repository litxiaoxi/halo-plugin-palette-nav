# Palette Nav 上网导航

独立运行的 Halo 2.x 上网导航插件。

- 前台独立页面：`/nav`
- 控制台管理页：`/console/palette-nav`
- 不依赖 Halo 官方「链接管理」插件

## 功能

- 分类、链接、搜索引擎、快捷导航的完整管理
- 6 种配色与夜间模式
- 时钟、日期、问候语、随机一言（本地文本）
- 多搜索引擎跳转、百度搜索建议（可关闭）
- 分类筛选、背景图片/视频切换、快捷导航菜单
- 响应式布局（8 / 6 / 4 / 3 列）
- 控制台仪表盘：链接数量、今日/累计浏览量、近 7 天 PV/UV 走势（服务端采集，可在设置中关闭）
- 内置默认导航数据：在没有任何导航数据的新实例上首次启用时自动导入分组、链接、搜索引擎与快捷导航；之后用户的修改和删除不会被恢复。默认数据不含访问统计
- 可选 MCP 工具：安装 Halo MCP Server 插件后，AI Agent 可通过 MCP 管理导航设置与四类导航数据

## 截图

### 六种主题色

| 紫色 | 蓝色 | 绿色 |
| :---: | :---: | :---: |
| [![紫色主题](docs/screenshots/nav-theme-purple.png)](docs/screenshots/nav-theme-purple.png) | [![蓝色主题](docs/screenshots/nav-theme-blue.png)](docs/screenshots/nav-theme-blue.png) | [![绿色主题](docs/screenshots/nav-theme-green.png)](docs/screenshots/nav-theme-green.png) |

| 粉色 | 橙色 | 青色 |
| :---: | :---: | :---: |
| [![粉色主题](docs/screenshots/nav-theme-pink.png)](docs/screenshots/nav-theme-pink.png) | [![橙色主题](docs/screenshots/nav-theme-orange.png)](docs/screenshots/nav-theme-orange.png) | [![青色主题](docs/screenshots/nav-theme-teal.png)](docs/screenshots/nav-theme-teal.png) |

### 背景图片与搜索引擎切换

| 背景图片（紫色） | 背景图片（蓝色） |
| :---: | :---: |
| [![背景图片紫色主题](docs/screenshots/nav-background-purple.png)](docs/screenshots/nav-background-purple.png) | [![背景图片蓝色主题](docs/screenshots/nav-background-blue.png)](docs/screenshots/nav-background-blue.png) |

[![切换搜索引擎](docs/screenshots/nav-search-engine.png)](docs/screenshots/nav-search-engine.png)

### 夜间模式

|                             紫色                             |                             蓝色                             |
| :----------------------------------------------------------: | :----------------------------------------------------------: |
| [![夜间模式紫色](docs/screenshots/nav-dark-purple.png)](docs/screenshots/nav-dark-purple.png) | [![夜间模式蓝色](docs/screenshots/nav-dark-blue.png)](docs/screenshots/nav-dark-blue.png) |



## 环境要求

- Halo **>= 2.27.0**（MCP 工具需安装 Halo MCP Server 插件 1.3.0 及以上版本；MCP Server 1.5.0 起自身要求 Halo >= 2.28.0，Halo 2.27.x 可搭配 1.3.x / 1.4.x）
- JDK 21
- Node.js >= 22.12、pnpm 10

## 开发与构建

```bash
# 前端依赖
pnpm -C ui install

# 构建插件 JAR
./gradlew build
```

产物：`build/libs/palette-nav-<version>.jar`，可直接在 Halo 控制台「插件 → 安装」上传。

## 插件设置

设置已合并到控制台 `/console/palette-nav` 的「设置」页签。插件不声明 Halo Setting，因此插件详情页没有设置入口，插件列表的「重置配置」也不会出现。没有保存过设置的新实例会使用内置默认值（站点名称、描述、关键词、品牌文字、紫色主题等）。共五组设置：

- **基本设置**：标题、描述、关键词、LOGO（支持上传 / 附件库 / 链接）、品牌文字、版权、ICP 备案号与图标、公安备案号与图标（图标留空时页脚只显示备案号文字）
- **访问统计**：访问统计开关（`enableVisitStats`）、页脚统计显示开关（`showFooterVisitStats`）与可信反向代理地址（`trustedProxyIps`）。记录开关关闭后不再记录新的访问，历史数据仍会展示；页脚开关独立控制是否在备案信息上方展示今日浏览、今日访客与累计浏览，默认关闭。只有来自本机回环地址或 `trustedProxyIps` 的 `X-Forwarded-For` / `X-Real-IP` 才会被采信，留空表示只信任本机代理。多级代理（CDN → nginx → Halo）需要逐一填写每一跳代理地址才能取到真实访客 IP
- **外观设置**：默认主题色、默认明暗模式、时钟、一言、导航栏显示分类图标开关、背景默认显示开关、背景媒体（图片或视频，支持上传 / 附件库 / 链接）。「导航栏显示分类图标」默认关闭，分类导航条只显示分类名称。「背景默认显示」关闭时首次访问只显示主题渐变，访客点击右上角背景按钮后才显示；开启后首次访问即显示背景，访客自己的切换选择仍会记住并优先
- **附件存储**：新增/编辑链接点击「获取」时，网站图标会先转存到 Halo 附件再引用；控制台通过「上传」添加的图标、LOGO 与背景也会存入这里指定的存储策略与附件分组。留空时使用上传界面中优先级最高的存储策略、不分组
- **搜索设置**：百度搜索建议开关（默认开启）

图标字段支持控制台内直接上传图片/SVG 文件、从 Halo 附件库选择、填写图片地址或粘贴 SVG 代码，底层兼容三种存储形式：

1. SVG 雪碧图引用（`<svg><use xlink:href="#pn-x"></use></svg>`，可用图标见 `palette-icons.js`；默认分类使用带微层次的彩色 `pn-cat-*` logo，默认链接与搜索引擎各用一枚自绘彩色实心徽标（`pn-<站点>`，颜色参照各站点品牌色，图形为原创隐喻），旧版通用 `pn-*` 线条图标保留并重绘供历史数据使用；旧版 6 个默认分类 id 会映射到对应分类 logo，其余 `lyicon-*`/`icon-*` 引用显示为通用链接图标）
2. 完整 SVG 代码（渲染时转为 base64 data URL 图片，脚本不会执行）
3. `http(s)://` 或站内 `/...` 图片地址（上传的文件会写入附件库）

新增/编辑链接时点击网址右侧的「获取」，会自动读取网页名称与图标；图标会下载并转存为 Halo 附件，表单保存的是附件地址，不再直接热链接目标站点。转存失败（例如目标站点拒绝访问或图标格式不受存储策略支持）时回退为原图标地址。目标网页无法读取时接口仍返回 200 并带 `fetched=false`，名称与图标按域名回退；该操作会写入附件，因此接口使用 POST。

## 公开 JSON 接口

其他主题或页面可以匿名读取与 `/nav` 相同的分类、链接、搜索引擎与快捷导航数据，以及页面展示配置：

```
GET /apis/api.palette-nav.halo.run/v1alpha1/nav
```

- 匿名与已登录用户均可访问，无需额外权限；返回 `application/json`，`Cache-Control: no-store`。
- 返回 `categories`（分类与链接）、`searchEngines`、`quickLinks`、`spriteHtml`、`contextPath`，以及 `site`（站点名、品牌、LOGO、描述、关键词）、`appearance`（配色、夜间模式、时钟、一言开关、背景）、`search`（百度联想开关）、`footer`（版权、ICP、公安备案）。
- 与 `/nav` 一致的部分是导航数据与展示配置；**不包含**页面每次随机生成的「一言」文案，也**不返回**访问统计（PV/UV）、`trustedProxyIps`、附件存储策略等运维字段。调用该接口不会计入 PV/UV。
- 图标字段 `iconHtml` 引用雪碧图符号（`<use href="#pn-*">`），调用方必须先把顶层 `spriteHtml` 注入页面，否则图标不显示。`copyright` 是已按白名单净化的 HTML。
- 所有站内地址（LOGO、背景、视频、备案图标）都是**根相对路径**，调用方需按 `url.startsWith("/") ? contextPath + url : url` 拼接一次；`contextPath` 在顶层返回，视频地址不再单独预处理。
- `searchUrl` 按本次请求的 `User-Agent` 选择模板；同时返回 `mobileSearchUrl`（未配置单独的移动端模板时为空），便于服务端渲染的调用方按访客自行选择，而不是继承自己的 UA。响应带 `Vary: User-Agent`。
- 同一 UA 类型（移动/桌面）与 `contextPath` 的结果缓存 30 秒，保存设置后最多 30 秒生效。
- 跨域请求由 Halo 的全局 CORS 配置处理（`/apis/**`），插件不额外设置 CORS 头。

## MCP 工具（可选）

插件通过 Halo 官方 [MCP Server](https://github.com/halo-dev/plugin-mcp-server) 的 `McpToolProvider` 扩展点贡献工具。`mcp-server` 是可选插件依赖（`>=1.3.0 & <2.0.0`）：未安装 MCP Server 时本插件照常安装与启用；安装并启用 MCP Server 后，工具会自动出现在「工具 → MCP 服务」的工具目录中。新贡献的工具不会自动加入已有访问密钥，需要在「MCP 服务」中新建密钥或为密钥勾选所需工具。注意 MCP Server 1.5.0 起将自身最低要求提升到 Halo 2.28.0，Halo 2.27.x 上请安装 1.3.x / 1.4.x。

MCP 协议名为 `palette-nav__<本地工具名>`，共 23 个工具，分三个分类：

- **导航页设置**
  - `get_nav_settings`：读取 general / appearance / search / icons 四组规范化后的设置与 `configVersion`
  - `update_nav_settings_group`：按 `group` + `patch`（扁平 JSON Merge Patch，`null` 恢复默认值）+ `expectedVersion` 更新单组设置，保留其他分组与未知配置项
- **导航数据**
  - 分类：`list_nav_categories`、`create_nav_category`、`update_nav_category`、`delete_nav_category`（级联删除分类下链接）
  - 链接：`list_nav_links`（必须指定具体分类，或 `orphaned=true` 查孤儿链接，没有「全部链接」模式）、`create_nav_link`、`update_nav_link`、`delete_nav_link`、`move_nav_links`、`copy_nav_links`
  - 搜索引擎：`list_nav_search_engines`、`create_nav_search_engine`、`update_nav_search_engine`、`delete_nav_search_engine`
  - 快捷导航：`list_nav_quick_links`、`create_nav_quick_link`、`update_nav_quick_link`、`delete_nav_quick_link`
  - 排序：`reorder_nav_items`（按 `kind` + 有序 `orderedNames` + `expectedVersions` 整表按 10 递增重编号；链接按 `categoryName` 分类重排）
- **导航页工具**
  - `fetch_nav_link_meta`：读取目标网页名称与图标，并在页面可读时把图标转存为 Halo 附件
  - `get_nav_stats`：读取仪表盘统计（链接数、今日/累计 PV、今日 UV、近 7 天走势）

行为约定：

- 更新设置、更新/删除单条实体、移动链接和重排都必须传入读取时返回的版本号（设置用 `configVersion`，实体用 `expectedVersion`；`move_nav_links` 与 `reorder_nav_items` 用 `expectedVersions` 映射覆盖每个涉及的实体）。版本过期或底层并发写入冲突返回 `VERSION_CONFLICT`，避免覆盖控制台里的并发修改。新建实体与复制链接不需要已有实体版本，排序基于服务端最新数据计算。
- 错误码：`INVALID_ARGUMENT`、`NOT_FOUND`、`VERSION_CONFLICT`、`FORBIDDEN`、`INTERNAL`。
- 字段校验与服务端规则一致：URL 仅允许 `http(s)` 或站内 `/` 路径（搜索模板仅 `http(s)`），图标拒绝含脚本/事件属性的 SVG，枚举值与长度超限直接报错；新建条目的排序值追加到当前末尾（最大 sort + 10），移动链接到其他分类时追加到目标分类末尾，已在目标分类的链接会跳过。移动、复制和重排会在中途失败时尽力回滚已完成的变更。
- 访问密钥由 MCP Server 校验并按其工具白名单放行；工具权限回调再校验调用方已认证。设置写入仍限定在 `palette-nav-config`。

## 安装、升级与卸载

- **安装**：控制台「插件 → 安装」，上传 `palette-nav-<version>.jar` 后启用。首次启用且四类导航数据都为空时，会导入一次内置默认数据；之后即使清空数据也不会再次导入（除非手动删除 `palette-nav-defaults-state` ConfigMap）。
- **升级**：在插件列表使用「升级」上传新版本 JAR。已创建的导航数据、访问统计与 `palette-nav-config` 设置都会保留。Windows 下如果在线升级提示文件被占用（运行中的 JVM 锁住了旧 JAR），请先停用插件或停止 Halo，替换工作目录 `plugins/palette-nav-*.jar` 后重新启动。
- **卸载**：在插件列表卸载。Halo 不会删除插件创建的自定义资源；设置保存在独立的 `palette-nav-config` ConfigMap 中，插件未把它声明为 `spec.configMapName`，因此即使勾选「卸载并删除配置」也不会删除这些业务设置。重新安装同版本插件后分类、链接、搜索引擎、快捷导航、访问统计和设置都会恢复；如需彻底清理，请在卸载前删除业务数据，或直接清理 `palette-nav.halo.run` 命名空间下的资源与 `palette-nav-config`、`palette-nav-defaults-state`。

## 权限

插件只申请完成自身功能所需的权限，不读写其他插件或系统配置：

- `plugin:palette-nav:manage`：访问 `/console/palette-nav`，管理四类导航数据、拖拽排序、分类级联删除、读取仪表盘，以及读写本插件设置（`configmaps` 的 `get`/`update` 通过 `resourceNames` 限定为 `palette-nav-config`，没有创建任意 ConfigMap 的权限）。
- 附件相关：上传图标/背景文件并读取 Halo 附件库（`attachments` 读取与上传、存储策略/分组读取）。
- `/nav` 与公开 JSON 接口 `GET /apis/api.palette-nav.halo.run/v1alpha1/nav` 是公开资源，不需要登录或额外权限（对应的 `palette-nav-role-public` 角色同时聚合到 `anonymous` 与 `authenticated`，仅授予该资源的 `get`/`list`）。

## 隐私与第三方服务

- **访问统计（默认开启，可在设置中关闭）**：`/nav` 每次成功渲染会增加一次浏览量（PV）。独立访客（UV）按「当天随机盐 + 客户端 IP + User-Agent」的截断 SHA-256 哈希按天去重，**不保存原始 IP 或 User-Agent**；盐每天更换，不同日期无法关联同一访客。每位访客的 `NavVisitVisitor` 记录保留当天与前一天（用于覆盖跨零点请求和轻微时钟漂移），更早的记录会在下次清理时删除；每日聚合的 PV/UV 计数（`NavVisitStat`）会长期保留以展示仪表盘。关闭统计后不再记录新访问，历史数据仍会展示。
- **反向代理与真实 IP**：只有来自本机回环地址或设置中 `trustedProxyIps` 的 `X-Forwarded-For` / `X-Real-IP` 会被采信，其余请求一律使用 TCP 对端地址，避免访客伪造 IP 刷高 UV。多级代理（CDN → nginx → Halo）需要列出每一跳代理地址。
- **百度搜索建议（默认开启，可在设置中关闭）**：开启时，搜索框在输入过程中会把当前关键词发送到 `suggestion.baidu.com` 以获取联想词；关闭后不再发起该请求。
- **目标网页抓取**：「获取」按钮只在管理员点击时访问目标网页，用于读取标题与图标；访客访问 `/nav` 不会触发对目标站点的抓取。转存的图标会写入 Halo 附件。
- 除上述情况外，插件不向第三方发送遥测数据。导航卡片与快捷导航指向的站点由管理员配置，访客点击后会跳转到相应站点，其隐私政策由该站点负责。

## 安全说明

- 链接与图片地址只接受 `http/https` 或站内 `/` 路径；`javascript:`、`data:`、协议相对 URL 会被拒绝，图片/背景不接受页内锚点 `#`。
- 图标在服务端经过白名单过滤后再输出，控制台预览使用同一套规则。
- 从目标网页抓取的图标只接受 PNG/JPEG/GIF/WebP/ICO/BMP/AVIF 的魔数校验结果；SVG 不会转存为附件（Halo 内联展示附件时可能执行其中的脚本），而是保留原地址并通过 `<img>` 引用。
- `/nav` 为公开页面；排序与分类级联删除接口仅对拥有 `plugin:palette-nav:manage` 权限的角色开放。
- 「获取」使用插件内置的出站客户端：先解析并校验目标地址，再连接已校验的 IP（防 DNS rebinding），逐跳校验重定向，限制响应大小与超时，并按文件魔数识别图片。为了固定连接地址，它不经过 Halo/系统的 HTTP 代理与自定义 CA 配置；若部署环境必须经代理访问外网，需要额外改造。
- 出站目标默认拒绝 loopback、link-local、multicast、RFC1918 私有网段、CGNAT 与文档/保留网段，不提供内网白名单。内网站点仍可手动填写名称与图标，只是「获取」不会抓取内网页面。
- 版权信息在服务端经过 jsoup 白名单净化后再输出到 `/nav`：仅保留链接、加粗、斜体等文本级 HTML，`script`、事件属性、`style`、`iframe` 等会被移除；「自定义页脚代码」字段已移除。拥有 `plugin:palette-nav:manage` 的角色无法通过设置页向公开页面注入脚本。

## 目录

```
src/main/java/cn/litx/palettenav/   后端
src/main/java/cn/litx/palettenav/mcp/  可选 MCP 工具（依赖 MCP Server 插件 API，仅编译期）
src/main/resources/templates/       前台 Thymeleaf 模板
src/main/resources/static/nav/      前台静态资源
ui/                                 控制台 ESM 前端
src/main/resources/data/            内置默认导航数据（nav-defaults.json）
docs/screenshots/                   README 截图
```

## 支持与反馈

- 问题反馈：<https://github.com/litxiaoxi/halo-plugin-palette-nav/issues>
- 源码与更新日志：<https://github.com/litxiaoxi/halo-plugin-palette-nav>

## License

MIT。

插件内的图标、默认导航数据、背景图与 LOGO 均为本项目自制或已取得授权；不再随包分发第三方图标集。默认导航数据中的品牌名称与网址仅用于指向对应服务，相关商标归各权利人所有。详见 [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md)。
