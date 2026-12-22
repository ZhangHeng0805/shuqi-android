# 送气助手（液化气瓶配送记账）

原生 Android（Kotlin + Jetpack Compose）单机版，数据存手机本地 SQLite，不需要服务器、不需要联网。

作者：星曦向荣　邮箱：zhangheng_0805@163.com

当前版本：`1.1.3`（versionCode 14）

## 界面

真机截图（Redmi / Android 16，1220×2712）。客户的店名和头像已打码，金额是演示数据，不是真实营业数据。

| 工作台 | 客户列表 | 报表 · 概览 |
|:--:|:--:|:--:|
| <img src="docs/screenshots/01-workbench.png" width="250" alt="工作台"> | <img src="docs/screenshots/02-customers.png" width="250" alt="客户列表"> | <img src="docs/screenshots/03-report.png" width="250" alt="报表概览"> |
| 六个入口进各功能；今日要提醒直接给欠款、欠瓶；今日统计按瓶种拆开 | 欠款、欠瓶一眼可见；左滑删除；顶部搜名字 / 电话 / 地址 / 备注 | 近 7 天卖气柱状图，点柱子看当天明细；下面是卖气与充气汇总 |

| 开单 | 记账单 |
|:--:|:--:|
| <img src="docs/screenshots/05-order.png" width="250" alt="开单"> | <img src="docs/screenshots/04-cashbook.png" width="250" alt="记账单"> |
| 勾瓶数即算小计；收回空瓶可挂这一单；三个渠道组合收款，差额自动挂账 | 每天记手里的现金 / 微信 / 支付宝，和上次结余对照；开销单独记 |

## 现在能做什么

### 客户

| 能力 | 说明 |
| --- | --- |
| 建档 | 姓名必填；电话 0～n 条、地址 0～n 条，每条可自定义便签名（本人/老婆/店…），条数不限 |
| 电话 | 可从通讯录选号；号码后「拨号」一键进系统拨号盘（不直接外拨） |
| 地址 | 「地图选点」统一入口：加载当前位置 → 搜索按距离排序 → 也可直接点地图上已有的地点取坐标 |
| 来电识别 | 来电号码命中客户电话时弹提示，附带该客户最近一次开单信息；后台也能收到系统通知 |
| 详情页 | 总消费、总用气、欠款、欠瓶；历史开单 / 收款记录 / 退瓶记录三个标签并列，各自带日期检索 |
| 排序 | 有提醒的客户排前面，其余按最近往来 |
| 删除 | 列表左滑（QQ 聊天那种）删除，客户也可删 |

### 开单 / 收款

- 选客户 → 勾瓶数（可手输）→ 当场调价 → 组合收款（现金/微信/支付宝可同时填）→ 差额自动挂账。
- 快捷收款：全额收现、全额微信、全额支付宝各一键，省输入。
- 收回空瓶可手输，可挂在这单上，也可以单独退瓶。
- 开单记录可编辑（整单重算欠款欠瓶）、可删除（左滑）；顶部小结统计总瓶数与每种瓶数。
- 收款按钮上直接显示当前欠款金额；每笔收款可关联到具体订单，冲减那单的欠款。
- 未结清口径 = 钱没付清 **或** 欠瓶没还清。

### 充气 / 库存

- 充气：空瓶拉去气站，按拉回满瓶数算充气费；拉走空瓶数单独记；已付/欠气站分开。
- 库存：满瓶、待充空瓶、客户欠瓶分开算；每个瓶种可填期初结存，瓶种可新增、可报废。
- 库存变更逐条留记录，报表里「每日结存」与「库存变更」做成并列标签，都支持日期检索；每日结存从有期初数据那天开始算，不倒退补 14 天。
- 瓶种多于一种时，报表「库存」的合计下面按瓶种拆开列（大瓶 满/空/欠、小瓶 满/空/欠），每日结存每一天也带一行同样的明细；每种加起来必然等于那一行的合计。明细是按各瓶种的进销分别倒推的，跟总量那条线同源，不另存一份表。
- 瓶数旁边显示每种瓶数，点一下弹详情。

### 报表 / 记账单

- 概览：卖气、充气、库存、瓶种明细；近 7 天卖气图在日期检索之上，柱子可点开看当天数据。
- 开单：分类筛选 + 条数，行内显示「欠瓶」标记；点客户名进客户详情。
- 充气：在日期检索下面再加「全部 / 未付清 / 已付清」一层，条数和合计（已付、欠气站）都只算筛出来的那几条，欠款一眼捞得出来。
- 各标签用 Tab 分页，避免一页拉到几百屏；每个标签的滚动位置都记在 `ReportUi` 里，切走再回来不会跳回顶部；长列表带「回到顶部」。
- 记账单：按天记手里的现金/微信/支付宝，可补记历史日期；开销同样可补录并支持日期检索。

### 备份 / 同步

- 导出 JSON，可设口令加密（AES-GCM + PBKDF2，留空即明文）；导入时自动认出密文并要口令。
- 每份备份带整体 SHA-256 校验值，文件被改过或传坏直接拒绝导入。
- 覆盖导入前自动快照到应用私有目录（gzip，只留最近 5 份），备份页可一键还原。
- 局域网扫码同步：一次性 token + 加密传输 + 6 位配对码，发完自动关服务；主机的二维码用一次就在页面上标成「已作废」，要再发得点「重新开启同步」换新码。
- 导出、导入、局域网收发都带进度条（已打包多少条 / 已收多少字节），几万单也不会看着像卡死。
- 「数据库维护」一键 `VACUUM` + `wal_checkpoint`，删单改单多了能回收文件空洞。

## 工程结构

```
app/src/main/java/cn/zhangheng/shuqi/
├── MainActivity.kt          入口（权限、来电监听注册）
├── ShuqiApp.kt              Application：进程一起来就初始化数据库（避免首帧前 NPE）
├── data/
│   ├── Data.kt              数据类 + SQLiteOpenHelper（建表、种子瓶种：大瓶 15kg 95/68、小瓶 5kg 45/32）
│   ├── Repo.kt              所有 SQL：库存结存、客户欠款欠瓶、开单、充气、日报、记账单
│   ├── Backup.kt            备份导出 / 导入（JSON，按业务键对齐）+ 校验值 + 自动快照
│   └── BackupCrypto.kt      AES-GCM 加解密、SHA-256、配对码、会话密钥
├── net/
│   ├── LanServer.kt         局域网同步用的极简 HTTP 服务（一次性 token + 加密体）
│   └── Qr.kt                二维码生成（ZXing core）
├── util/
│   ├── Loc.kt               定位（GCJ02）
│   ├── Coord.kt             WGS84 / GCJ02 / BD09 转换
│   ├── Contacts.kt          通讯录选号
│   └── CallWatch.kt         来电监听 + 通知
└── ui/
    ├── Theme.kt             配色（主色 #2563EB）
    ├── Common.kt            AppBar / 卡片 / 数字框 / 输入法类型 / 左滑删除 / 回顶按钮 / 库存详情弹窗
    ├── UiState.kt           工作台、客户列表的滚动位置与搜索词（可随进程恢复）
    ├── HomeScreen.kt        工作台
    ├── CustomersScreen.kt   客户列表（未结算置顶 + 拼音首字母分组 + 右侧字母条）
    ├── CustomerEditScreen.kt 客户新增 / 编辑
    ├── CustomerDetailScreen.kt 客户详情（用气、欠瓶、开单/收款/退瓶三个标签）
    ├── BillScreen.kt        开单（含改单）
    ├── FillScreen.kt        记一笔充气
    ├── StockScreen.kt       库存结存
    ├── ReportScreen.kt      报表（概览 / 开单 / 充气 / 库存 / 排行）
    ├── TypesScreen.kt       气瓶种类与价格
    ├── Screens3.kt          备份与恢复
    ├── CashScreen.kt        记账单
    ├── SyncScreen.kt        局域网扫码同步
    ├── QrScanScreen.kt      扫码
    ├── MapPicker.kt         地图选点
    ├── MapHolder.kt         地图 View 复用（避免 Surface 销毁崩溃）
    ├── NavScreen.kt         内置简易地图与路线
    ├── Charts.kt            柱状图
    ├── DayPicker.kt         日期选择
    └── App.kt               路由与底部导航（栈用 rememberSaveable，被杀进程后能回到原页）
```

## 数据库

`gas.db`，version 8，15 张表：

```
bottle_type   瓶种（名称/重量/售价/充气价/是否启用）
customer      客户
customer_phone  客户电话（多条，带便签名）
customer_addr   客户地址（多条，带便签名 + 坐标）
bill / bill_item      开单与明细
empty_return  收回空瓶（可挂单，也可独立退瓶）
repay         收款（带方式、可关联 bill_id）
fill / fill_item      充气
opening       期初结存
stock_adj     库存变更（新增 / 报废）
cash_day      每日日结（现金/微信/支付宝三渠道）
cash_out      开销
daily_stat    按天的汇总（卖气/收款/充气/退瓶/调整，报表和每日结存直接读这张）
cust_balance  按客户的欠款与欠瓶（客户列表、欠款汇总直接读这张）
```

后两张是 v8 加的**汇总表**：老库升级时整份重算一次（`Repo.rebuildStatsOn`），之后每次写单只重建「那一天」和「那个客户」的两行——单日重建约 1ms，比每次进页面全表聚合快两个数量级。启动时会校验汇总表和原始数据是否对得上（`Repo.ensureStats`），对不上就整体重建，不会带着脏数据跑。

## 数据量大了以后

一千户、五万单（三年用量）的库在真机上测下来：

| 操作 | 优化前 | 优化后 |
| --- | --- | --- |
| 客户列表 | ~400ms | ~7ms |
| 报表（全部时间） | ~400ms | ~1ms |
| 库存每日结存 | ~350ms | ~5ms |

- 查询走了内存结果缓存（`Repo.memo`），任何写操作都会 `invalidate()` 整份作废，不会读到旧数。
- 汇总表扛住了聚合，`ANALYZE` 在 SQLite 上对这一类查询没有帮助，别再指望它。
- 备份导入不再「每写一条回库查一次」，先把已有的键读进内存判重，五万单的备份少掉十万次查询。


## 关键算法（库存四项）

```
满瓶 = 期初满瓶 + Σ拉回满瓶 − Σ卖出
空瓶 = 期初空瓶 + Σ收回空瓶 − Σ拉走空瓶
欠瓶 = Σ卖出 − Σ收回空瓶           （客户端持有的空瓶）
总瓶 = 满瓶 + 空瓶 + 欠瓶（+ 在气站 = 拉走未回）
```

客户欠款 = Σ(单笔应收 − 已付) − Σ收款；欠瓶同理按瓶逐单核销，未挂单的退瓶按时间 FIFO 补到最早的单上。

## 编译

改动后只做编译校验，不打 APK（要装到手机上再从 Android Studio 点 Run）：

```bat
set JAVA_HOME=<Android Studio 自带的 jbr 目录>
set GRADLE_USER_HOME=%USERPROFILE%\.gradle
cd /d <工程目录>
gradlew.bat compileDebugKotlin --console=plain
```

改过依赖时再补跑 `checkDebugDuplicateClasses`——依赖冲突只在打包期暴露，compile 看不出来。

**分享用的包**：`app/build.gradle.kts` 里只保留 `arm64-v8a` 一种 ABI，release 开 R8 混淆 + 资源压缩，APK 从 85MB 降到 51MB。代价是 32 位老手机装不上（2018 年后的机器基本都是 64 位）。release 沿用 debug 签名，不上架商店。

依赖全部走阿里云镜像（`~\.gradle\init.gradle`），Gradle 走腾讯镜像（`gradle\wrapper\gradle-wrapper.properties`）。

## 高德地图 Key（地图选点 / 搜地名 必填）

1. 打开 https://lbs.amap.com ，注册并登录 → 控制台 → 应用管理 → 创建新应用
2. 添加 Key，服务平台选 **Android 平台**，填入：
   - SHA1：填你自己签名文件的指纹（`keytool -list -v -keystore <你的签名>`，或 Android Studio 的 Gradle 面板 `signingReport`）
   - PackageName：`cn.zhangheng.shuqi`
3. 把 Key 写进**本机**的 `local.properties`（这个文件已 gitignore，不进仓库）：
   ```
   AMAP_KEY=你的Key
   ```
   也可以编译时传 `-PAMAP_KEY=你的Key`，或者设同名环境变量；都没有就留空，地图页会提示未配置。

Key 不写进 `gradle.properties`、不进仓库：它会被打进 APK，公开后相当于把每天的地图调用配额送人。

Key 为空时，客户编辑页点「地图」会显示注册说明，不会崩；「定位」按钮不依赖 Key，照样能用。

依赖版本：地图 3dmap:9.8.3 + 搜索 search:9.7.1。不要升 3dmap:10.x——它和搜索包都打包了 com.amap.apis.utils.core，会报 Duplicate class。改依赖后记得跑一次 checkDebugDuplicateClasses。

坐标口径：全库存 **GCJ02**（高德坐标系）。手机 GPS 给的是 WGS84，取点时自动转换；导航时百度地图再转 BD09。

## 地图与导航

- **选点**：`MapPicker` 进页面先取当前位置（失败也不挡路），搜索关键词按「离当前位置的距离」排序；也可以直接点地图上已存在的地点取坐标，不必手动挪图钉。
- **看地图**：`NavScreen` 地图上标两个点——目的地红钉（带客户名）、我的位置蓝钉；下面切换驾车/骑行/步行，画线 + 算里程和预计时间，不做语音播报。
- 手机装了高德/百度地图时，点导航会跳到对应 App 的路线规划页（只填终点、不直接开始导航，由用户在那边选路线方式）；没装就走内置地图。
- 高德 9.8.3 在 Android 16 上 `onDestroy` 必崩，`MapHolder` 全程复用同一个 MapView，永不 destroy。

## 图标

- 成品资源：`app/src/main/res/mipmap-*/ic_launcher.png`（圆角方）、`ic_launcher_round.png`（圆形）、`ic_launcher_foreground.png`（自适应图标前景）
- 自适应图标：`res/mipmap-anydpi-v26/ic_launcher.xml`，底色 `@color/ic_launcher_background` = `#1B4FD6`
- 设计稿与源素材：`design/icon/`（`icon-design.png` 设计说明、`bottle-art.png` 瓶体、`ic_launcher_1024.png` 商店大图）
- 重新生成：`powershell -File design\icon\make-icons.ps1`（改瓶体图或配色后跑一次即可，不需要联网）

## 备份与同步

### 文件备份

首页「备份与同步」入口，勾选要带走的数据种类（瓶种 / 客户 / 开单 / 收款 / 充气 / 库存 / 记账单）后：

1. **导出**：先设口令（至少 4 位，留空即不加密）→ 生成 `送气助手备份-YYYYMMDD-HHmm.json`（加密时文件名带「-加密」）→ 写进 `内部存储/Download/送气助手/`（Android 10+ 走 MediaStore，免存储权限；写不进才退回应用私有目录），同时弹分享。导出记录写明**文件位置**，可复制路径、可再发一次。
   - 导出记录里点文件（或「在文件里打开」）直接跳到系统「文件」的 `Download/送气助手`，一眼看到这份备份在哪；
   - 「删除」会连手机上的文件一起删掉，删前问一句，记录也同步清掉（只清记录用右上角「清空」，文件留着）。
2. **导入**：选文件 → 若是密文先输口令 → 弹窗二选一：
   - **合并**：保留现有数据，按业务键去重后只补缺的——两台手机互相同步用这个，重复导入不会重复记账。
   - **覆盖**：先清空勾上的种类再整份写入——换机整机恢复用这个；动手前自动存一份快照。

### 安全设计

| 措施 | 做法 |
| --- | --- |
| 加密 | AES-GCM（256 位），口令经 PBKDF2-HmacSHA256（6 万轮、16 字节随机盐）派生；文件头 `SHUQI-ENC-1:` 前缀用于识别密文 |
| 完整性 | 导出时把除 `check` 外的整份 JSON 算 SHA-256 写进 `check`，导入先比对，不符直接拒绝（老文件无 `check` 放行） |
| 防误覆盖 | 覆盖导入前整库快照到 `files/auto-backup/`，gzip 压缩后只留最近 5 份，备份页「自动快照」卡片可一键还原 |
| 传输 | 局域网同步的 payload 用一次性会话密钥加密，密钥只出现在二维码里，同一 Wi-Fi 抓包只能拿到密文 |
| 一次性 | 服务只服务一次，数据发完立刻关端口；要再发得重新点「开启局域网同步」 |
| 人工确认 | 两端都显示 6 位配对码（由会话密钥派生），对上了才说明是同一份数据 |

口令不写进文件、不落库，忘了就打不开——这一点在导出口令框里已经写明。

### 局域网扫码同步

两台手机连同一个 Wi-Fi（或一台开热点给另一台连）→ 主机勾数据种类、点「开启局域网同步」→ 屏幕出二维码（内容 `http://<内网IP>:<随机端口>/b?t=<一次性 token>&k=<会话密钥>`）→ 客机扫码拉取、自动解密 → 弹窗显示对面有多少客户/开单/收款/充气/记账 → 选「合并导入」或「覆盖」，可以逐类选合并还是覆盖。

- 主机侧是自实现的极简 HTTP 服务（`net/LanServer.kt`），不依赖任何服务器。
- **一张码只用一次**：数据整份写完，服务立刻关端口、线程退出，页面上的二维码换成「这张二维码已作废」并写明发给了谁；再要发一份得点「重新开启同步」，换新端口和新 token，旧码再也连不上。
- 扫码用 CameraX 预览 + ZXing 在 Y 平面解码，只识别送气助手的同步地址，扫到别的码会提示重扫。
- 明文 HTTP 需要 `android:usesCleartextTraffic="true"`，只在局域网内用；退出页面自动关服务。
- 同步完成会弹明确的「同步完成」提示，主机侧也有「已发给 xxx」回执，不用猜到底成没成。

### 对齐规则

不靠自增 id：瓶种按名字、客户按名字对齐（同名客户会补齐缺的电话/地址），开单按「客户 + 时间戳」判重、收款按「客户+时间+金额」、充气按「时间+金额」、记账单按日期，期初库存按瓶种只补不改。JSON 顶层带 `app: "shuqi-gas"`、`version`、`check`，选错文件会直接拒绝而不是写坏库。

## 常见问题

**Debug 报 "there are no runners for Android App: app"**
运行配置还在（`.idea/workspace.xml` 里的 module 是 `ShuqiGas.app`），只是没绑设备：
顶部工具栏 Run 按钮左边那个设备下拉，选 `Xiaomi 2407FRK8EC`；下拉是空的就先点右侧刷新。
还不行就 Run → Edit Configurations → 左下 app → Module 选 `app`、Deploy 选 `Default APK`、底部 Target 选 USB Device → Apply。

**启动/退出地图时 SIGABRT：`pthread_mutex_lock called on a destroyed mutex` in `hwuiTask0`**
地图页的 Surface 被拆掉时渲染线程还在用。现在的写法是：地图先放进 `FrameLayout` 容器，
`onDispose` 里先 `onPause()` + `removeAllViews()` 把 Surface 摘掉，并且**不调用** `onDestroy()`。
改这块时别把 `onDestroy()` 写回 `onDispose`（高德 9.8.3 在 Android 16 上必崩）。

**来电识别没反应**
需要「电话」权限 + 来电监听服务存活。ROM 杀掉后台就走系统通知兜底；部分 ROM 还要在设置里给「自启动」「后台弹出界面」放行。

## 还没做

- 跨网络（不在一起）的实时同步，现在只有同一 Wi-Fi 下的扫码同步和文件合并
- 月结报表、打印
- 备份口令找回（设计上不可找回）
