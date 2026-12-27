# 拾座 · 自习室座位预约系统

面向 Java 全栈求职练习的校园模拟项目。房间、座位和占用信息都是项目样例，没有对接校方系统。客户端是 Vue 3，Spring Boot 同时提供静态页面和 JSON 接口。桌面入口使用本机 MySQL 8.4，源码独立启动默认使用 H2 文件数据库。

![拾座选座界面](docs/preview.png)

## 从 GitHub 克隆后启动

需要 JDK 17 或 21、Maven 3.9 和可用的 Maven 依赖源。在仓库根目录执行以下命令。

```sh
mvn clean package
java -jar target/study-seat.jar --server.port=18271
```

打开 [选座页面](http://127.0.0.1:18271/) 或 [交互学习手册](http://127.0.0.1:18271/guide.html)。点击「使用演示账号一键体验」即可操作。默认使用 H2 文件库，启动时自动建表。要通过 HTTP 验证并发，可运行 `node tools/race.mjs --confirm --port 18271`，该操作会写入测试数据，详见下方复测说明。

仓库仅包含源码、测试、示例数据生成逻辑与文档。下文涉及桌面启动文件、app 目录、附带的运行环境和 18270 端口的说明仅适用于另行打包的 Windows 便携版。

## Windows 便携版的第一次使用

1. 在 Windows x64 上打开整个项目目录，双击 **01 启动拾座.cmd**。首次启动会创建本机数据库，随后自动打开 http://127.0.0.1:18270/ 。
2. 选明天上午，试试靠窗且有电源的 A01。点「确认预约」，再选「使用演示账号一键体验」。也可以手动输入账号 `student` 和密码 `Study2027`，或者注册个人练习账号。
3. 在二次确认窗口提交。打开「我的预约」可取消，历史记录会保留。若要体验竞争，可在浏览器隐私窗口注册第二个账号。
4. 点击网页的「学习手册」可以读取本机接口，在项目根目录双击 **02 学习手册.html** 可以离线阅读。手册有 SQL、并发推演、简历示例和面试练习。
5. 关闭网页后服务仍在运行。双击 **03 停止服务.cmd** 可停止这个项目的 Java 和 MySQL 进程。重开页面时再双击启动文件。项目没有设置开机自启。

## 从源码运行

在本目录打开 PowerShell。使用 JDK 17 或 21，JAVA_HOME 指向该 JDK。完整包中的 `mvnw.cmd` 优先调用附带的 Maven 3.9.11，单独拷贝源码后会改用系统 Maven。第一次编译需要联网获取依赖。前端已随项目提供，无需安装 Node.js 或启动前端构建服务。

```powershell
.\mvnw.cmd clean package
if ($LASTEXITCODE -eq 0) {
    & "$env:JAVA_HOME\bin\java.exe" -jar target/study-seat.jar --server.port=18271
}
```

访问 http://127.0.0.1:18271/ 。此副本使用 `source/data/study-seat.mv.db`，不影响桌面版的 MySQL 数据。按 Ctrl+C 可停止。改动源码后先在此副本验证，若要更新桌面版，先在项目根目录双击停止服务，备份原 jar，再把 `source/target/study-seat.jar` 复制到 `app` 目录替换同名文件。更改已有表结构时需另做迁移。

### 切换到自己的 MySQL 库

先由数据库管理员建一个空的 utf8mb4 数据库，为专用账号授予该库 SELECT、INSERT、UPDATE、DELETE、CREATE、INDEX、REFERENCES 权限。在临时 PowerShell 窗口中运行下列命令，按提示输入数据库凭据。

```powershell
$env:SPRING_DATASOURCE_URL = 'jdbc:mysql://127.0.0.1:3306/study_seat?connectionTimeZone=Asia/Shanghai&characterEncoding=UTF-8'
$env:SPRING_DATASOURCE_USERNAME = Read-Host '数据库用户名'
$env:SPRING_DATASOURCE_PASSWORD = (Get-Credential -UserName $env:SPRING_DATASOURCE_USERNAME -Message '填写本机 MySQL 密码').GetNetworkCredential().Password
& "$env:JAVA_HOME\bin\java.exe" -jar target/study-seat.jar --server.port=18271
```

关闭临时窗口即可结束该窗口内的环境变量设置。新数据库会根据 `schema.sql` 建表。预先设置 `$env:APP_DEMO='false'` 可跳过示例用户和示例占位，原有账号和数据不受影响。

## 阅读代码的顺序

| 文件 | 看什么 |
| --- | --- |
| src/main/resources/static/index.html、app.js、app.css | 组件视图、时段切换、筛选、请求序号和错误状态 |
| src/main/java/cn/studyseat/BookingController.java | 查座、预约和取消的 HTTP 入口 |
| 同目录 StudySchedule.java | 北京时间、7 日边界和 3 个固定时段 |
| 同目录 BookingService.java | LEFT JOIN 查询、事务写入、唯一冲突与取消时的行锁 |
| 同目录 AuthController.java、SameOriginFilter.java | BCrypt 口令、会话与本机来源限制 |
| src/main/resources/schema.sql | 用户、座位、预约历史和占用表的键及索引 |
| src/test/java/cn/studyseat/StudySeatTests.java | 8 项自动测试，包含两个并发用例 |

## 最小接口练习

```powershell
$base = 'http://127.0.0.1:18270'
$seats = Invoke-RestMethod "$base/api/seats"
$seats.Count
$seats | Where-Object { $_.status -eq 'FREE' -and $_.window -and $_.power }
```

登录前也可查座。支持 `?date=YYYY-MM-DD&slot=1`，日期含今天起 7 天，时段 1、2、3 分别是上午、下午、晚上。查座返回全部 72 个座位，每条含 id、code、room、power、window、status。状态值分别为 FREE、MINE、TAKEN、DISABLED。预约时提交 seatId、date、slot，用户 ID 从会话读取。

两个请求同时命中同一空座时，数据库的 `UNIQUE (seat_id, booking_date, slot_id)` 保证最多只有一条占用。另一个唯一键 `(user_id, booking_date, slot_id)` 限制一人多座。插入预约历史与写入占用在同一个事务内，冲突返回 409，失败的历史也会回滚。取消时通过用户 ID 与预约 ID 加锁，删除相应占用并更新取消时间。已结束的记录保留原始数据。

## 复测

- `.\mvnw.cmd test` 在 H2 内存库中运行测试，覆盖登录校验、日期、维护、越权、取消复订和并发等。
- 可选的 HTTP 并发脚本需要 Node.js 18 或更高版本。启动目标实例后，在本目录运行 `node tools/race.mjs --confirm`。加 `--port 18271` 可换成练习副本。
- HTTP 脚本会新建 8 个随机账号，成功时留下 3 条已取消的预约历史。测试不使用个人账号，会自动尝试释放所订座位。只在自己的练习数据库运行。
- 本次在独立的 MySQL 8.4.13 测试库验证。8 人同时争 1 座及 1 人同时争 8 座，每组均为 1 个 HTTP 201 和 7 个 HTTP 409。其他账号取消返回 404，本人取消后可由另一人订回。这个结果验证约束行为，不代表生产环境吞吐量。

## 文件与故障排查

- `app/data` 保存本机数据库和自动生成的连接凭据。备份前先停止服务，再备份整个目录。分享给他人时使用未运行的原始压缩包，切勿发送已运行目录中的 data 或 logs。
- 先查看 `app/logs/launcher-error.log`、`app/logs/study.log` 和 `app/data/db/study-db.log`。端口 18270 用于网页，18279 用于 MySQL，都只监听 127.0.0.1。启动失败时请先检查端口冲突、是否解压完整及目录写权限。
- 当前为本机模拟系统。部署到公开网络前需要单独处理域名和来源校验、TLS、会话策略、账号管理、权限审计、数据库备份和限流，关闭示例数据并使用全新凭据。
- Windows 便携包内含基于 Eclipse Temurin 21 生成的运行环境、MySQL Community Server 8.4.13.1、Apache Maven 3.9.11 和 Vue 3.5.22。相应许可位于 app/runtime/legal、app/mysql/LICENSE、app/maven/LICENSE 与 src/main/resources/static/VUE-LICENSE.txt。Java 依赖见 pom.xml 与可执行 jar 内的 BOOT-INF/lib。

