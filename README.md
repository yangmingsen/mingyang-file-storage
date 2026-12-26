# mingyang-file-storage

明阳文件存储服务（新后端），用于接替旧 `file-storage/storage` WebFlux 服务。
技术栈：**Java 21 + Spring Boot 3.5.16 + Tomcat 虚拟线程 + MyBatis-Plus 3.5.16 + MySQL**，采用传统 Servlet 阻塞式业务模型，直接读写旧库 `file_storage_test` 与既有磁盘目录，**存量数据零迁移**。

## 技术栈与运行条件

| 项 | 值 |
|---|---|
| JDK | 21（本机 `D:/usr/local/jdk-21.0.6`） |
| Spring Boot | 3.5.16 |
| MyBatis-Plus | 3.5.16（分页以 `selectCount + LIMIT` 实现，不依赖额外分页插件包） |
| MySQL 驱动 | mysql-connector-j 8.0.33 |
| 虚拟线程 | `spring.threads.virtual.enabled=true`（Tomcat 每请求虚拟线程） |
| 打包产物 | `target/mingyang-file-storage.jar` |

## 构建与启动

```bash
# 需先安装客户端 SDK（后端复用其 DTO/常量/枚举）
cd ../mingyang-file-storage-client && mvn clean install

# 打包后端
export JAVA_HOME="D:/usr/local/jdk-21.0.6"
mvn -f "D:/Project/personal/Java/mingyang-file-storage/pom.xml" clean package

# 启动（dev，端口 8005）
cd "D:/Project/personal/Java/mingyang-file-storage"
unset SERVER__PORT SERVER__HOST
java -jar target/mingyang-file-storage.jar --spring.profiles.active=dev --server.port=8005
```

> **本机注意**：环境变量 `SERVER__PORT=51230` 会覆盖 yml 端口，本地启动务必 `unset SERVER__PORT SERVER__HOST` 并显式加 `--server.port=8005`。压测虚拟线程钉住可用 `-Djdk.tracePinnedThreads=full`。

## 接口总览

### 业务接口 `/file/storage/**`（沿用旧版 `token / sysId / reqId` 授权头）

| 方法 | 路径 | 鉴权 | 说明 |
|---|---|---|---|
| POST | `/file/storage/upload` | 需要 | multipart 字段 `file`，流式落盘 + MD5 + 写 `t_file_meta` |
| GET | `/file/storage/download/{id}` | 免鉴权 | 按 `file_id` 下载（Content-Disposition attachment） |
| GET | `/file/storage/preview/{id}` | 免鉴权 | 按 `file_id` 预览/内联返回 |
| DELETE | `/file/storage/delete/{id}` | 需要 | **软删除**（标记 `deleted=1`，移入回收站，磁盘文件保留） |
| GET | `/file/storage/get-meta-info/{id}` | 需要 | 返回 `FileMetaVo`（含 `absolutePath`） |
| GET/POST | `/file/storage/download/{id}`、`preview/{id}` | 免鉴权 | 支持 `Range` 断点下载（206 / 416） |
| GET | `/file/storage/thumbnail/{id}?size=` | 免鉴权 | 图片/PDF 首页缩略图（缓存于 `.thumb/`） |
| GET | `/file/storage/preview-text/{id}` | 免鉴权 | 纯文本/PDF/Office 内容抽取预览 |
| POST | `/file/storage/chunk/init` | 需要 | 分片上传初始化（md5 命中秒传 `instant=true`） |
| GET | `/file/storage/chunk/status?sessionId=` | 需要 | 查询已上传分片（断点续传） |
| POST | `/file/storage/chunk/upload?sessionId=&chunkIndex=` | 需要 | 上传单个分片（幂等） |
| POST | `/file/storage/chunk/complete?sessionId=` | 需要 | 按序合并、MD5 去重、配额校验、写元数据 |
| DELETE | `/file/storage/chunk/abort?sessionId=` | 需要 | 取消会话并清理临时分片 |

- 授权头缺失 → `400`；token 与 `t_authorized_system.auth_token` 不匹配 → `401`；
- 鉴权通过后写 `t_request_log`；`filter.excludePath` 前缀免鉴权，日志记 `unknown`；
- 响应统一 `BaseResponse`（`000000` 成功 / `999999` 失败）；单片与分片上传均做 **MD5 去重秒传** 与 **系统容量配额校验**（超限 400）。

### 管理接口 `/admin/**`（独立 admin 登录态，`Authorization: Bearer <token>`）

| 方法 | 路径 | 说明 |
|---|---|---|
| POST | `/admin/login` | 账号密码登录，签发 HMAC-SHA256 无状态令牌（免登录） |
| GET | `/admin/me` | 当前管理员用户名 |
| GET | `/admin/overview` | 容量/按系统/按类型/近14天趋势/后端配置 |
| GET | `/admin/files` | 文件分页（keyword/sysId/日期筛选 + exists 标记 + 预览/下载地址） |
| DELETE | `/admin/files/{fileId}` | 删除文件（复用业务删除逻辑） |
| GET | `/admin/systems` | 授权系统列表 |
| POST | `/admin/systems` | 新增授权系统 |
| PUT | `/admin/systems/{id}` | 修改授权系统 |
| DELETE | `/admin/systems/{id}` | 删除授权系统 |
| GET | `/admin/logs` | 请求日志分页（reqSysId/reqPath/日期筛选） |
| GET | `/admin/recycle` | 回收站列表（软删除文件） |
| POST | `/admin/recycle/restore?fileId=` | 从回收站恢复 |
| DELETE | `/admin/recycle/{fileId}` | 彻底删除（删磁盘 + 元数据） |
| DELETE | `/admin/recycle` | 清空回收站 |
| GET | `/admin/inspect` | 磁盘与数据库一致性巡检（缺失/孤儿文件） |
| GET | `/admin/quotas` | 各系统配额与用量 |
| PUT | `/admin/quotas` | 设置系统配额（maxSize/maxFiles/enabled） |
| DELETE | `/admin/quotas?sysId=` | 移除系统配额配置 |

## 数据库升级（v2）

执行 `docs/sql/upgrade-v2.sql`（幂等，全为加字段/加索引/建新表，旧数据零迁移）：
- `t_file_meta` 增 `deleted`（默认 0）、`delete_time`、`idx_md5`、`idx_sys_deleted`；
- 新建 `t_upload_session`、`t_upload_chunk`（分片上传）、`t_system_quota`（配额）。

管理员默认账号见 `application.yml` 的 `admin` 节点（可用 `ADMIN_USERNAME` / `ADMIN_PASSWORD` 环境变量覆盖），**生产环境务必修改默认口令**。管理端查询不写 `t_request_log`，避免淹没第三方调用日志；已配置 CORS 与 OPTIONS 预检放行。

## 配置文件说明

- `application.yml`：端口 8005、虚拟线程开关、500MB multipart 上限、免鉴权前缀 `filter.excludePath`、`admin` 账号与令牌有效期/签名密钥；
- `application-dev.yml`：`file_storage_test` 库，磁盘根 `D:/TestEnv/file-storage/`，访问前缀 `http://api.filestoragetest.yms.top/file/storage/`，写策略 `RING`；
- `application-prd.yml` / `application-yyprd.yml`：`file_storage_prov` 库，端口 9005，磁盘根 `D:/Soft/PersonalSoft/Server/file-storage/data/`，访问前缀 `http://api.filestorage.yms.top/file/storage/`，写策略 `RING`；
- `logback-spring.xml`：日志配置。

## 设计说明

详见 [docs/DESIGN.md](docs/DESIGN.md)。
