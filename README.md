# NextThing Server

NextThing 是一款 Android 任务管理应用。这个仓库提供它的 Java 后端。手机端可以同步任务、用自然语言查询日程或提出修改，再在确认后把修改同步回设备。服务端保存每次 AI 运行的事件，回复中断后可以继续读取。

**项目导航**　[Android 客户端](https://github.com/WAsbry/NextThing) · [技术说明](技术说明.md) · [更新日志](更新日志.md)

技术说明以一次「把任务推迟一天」的请求为例，给出架构图、数据库表及两轮确认的时序图，也说明了多设备同时编辑时如何处理冲突。

## 服务入口

| 功能 | 路径 |
|---|---|
| 登录与令牌 | `/api/auth` |
| 客户端数据同步 | `/sync` |
| AI 对话、异步运行、流式回复与评测 | `/api/ai/chat`、`/api/ai/runs`、`/api/ai/evals` |
| 任务事件与复盘 | `/api/task-events`、`/api/task-reflections` |
| 知识来源与检索 | `/api/knowledge-sources`、`/api/knowledge-search` |
| 天气代理 | `/api/weather` |

## 构建

使用 JDK 17 和 Maven 3.9，在仓库根目录运行以下命令。Maven 会运行测试并生成可执行的 Spring Boot JAR。

```bash
mvn clean package
```

构建产物为 `target/nextthing-auth-1.0.0.jar`，沿用服务原有的 Maven 模块名。

## 本地运行

1. 创建 MySQL 数据库和可访问该库的账号。默认连接本机的 `nextthing` 数据库，可通过 `DB_URL` 和 `DB_USERNAME` 指定其他连接。
2. 在启动进程的环境中设置 `DB_PASSWORD` 和 `JWT_SECRET`。JWT 签名密钥使用随机生成的至少 32 字节密钥。支持的配置项见 [.env.example](.env.example)。
3. 运行 `java -jar target/nextthing-auth-1.0.0.jar`。默认端口为 `8080`。将 Android 客户端的 `BACKEND_BASE_URL` 指向设备能够访问的服务地址。

使用远程 AI 时配置 `DEEPSEEK_API_KEY`。启用 Qdrant 向量检索或和风天气时，分别配置对应的服务地址和凭据。默认值见 [application.yml](src/main/resources/application.yml)。

## 验证客户端能否连接

使用 `POST /api/auth/register` 注册测试账号，请求体包含 `username`、`email` 和 `password`。已有账号可用用户名和密码调用 `POST /api/auth/login`。取得响应中的 `data.accessToken` 后，将它作为 Bearer 令牌调用全量同步接口。

```bash
curl -H "Authorization: Bearer $ACCESS_TOKEN" http://localhost:8080/sync/full
```

将 `ACCESS_TOKEN` 设为刚取得的访问令牌。响应包含 `tasks`、`categories` 和 `serverTimestamp`。这一步只依赖应用和 MySQL，可以先验证认证与同步，再接入模型服务。
