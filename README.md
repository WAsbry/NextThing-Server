# NextThing Server

NextThing Android 客户端的 Java 后端，负责账号认证、任务同步、AI 对话与任务工具调用，也提供知识检索和天气代理接口。[Android 客户端](https://github.com/WAsbry/NextThing)

## 服务入口

| 功能 | 路径 |
|---|---|
| 登录与令牌 | `/api/auth` |
| 客户端数据同步 | `/sync` |
| AI 运行、流式回复与评测 | `/api/ai/runs`、`/api/ai/evals` |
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
