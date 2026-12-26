# mingyang-file-storage 设计与实现

## 1. 改造背景与目标

旧 `file-storage/storage` 使用 Java 8 + WebFlux + R2DBC，业务本身是文件流式 IO + 单表查询，响应式包装带来维护成本。新服务目标是：

- **技术栈升级**：Java 21 + Spring Boot 3.5 + 传统 Tomcat Servlet 阻塞模型 + MyBatis-Plus；
- **虚拟线程**：`spring.threads.virtual.enabled=true`，Tomcat 每请求由虚拟线程执行，天然契合 JDBC/文件读写这类阻塞 IO，无需改造业务为响应式；
- **平滑接替**：沿用旧库 `file_storage_test`、三张表、磁盘目录规则、雪花 ID 参数、HTTP 路径与报文契约，**存量文件与元数据直接可读写，零迁移**；
- **新增管理能力**：补齐管理后台所需的分页/统计/授权系统/日志接口，并配独立 admin 登录态，与业务授权头体系隔离。

## 2. 分层架构

```
top.yms.storage
├── FileStorageApplication                # 启动类
├── config/
│   ├── StorageProperties                 # storage.base.{path,url} + storage.write-strategy
│   ├── AdminProperties                   # admin.{username,password,secret,token-hours}
│   ├── BeanConfig                        # IdWorker(0,2)、@EnableConfigurationProperties
│   └── WebMvcConfig                      # 注册两个拦截器 + CORS
├── interceptor/
│   ├── StorageAuthInterceptor            # /file/storage/** 授权头校验 + 请求日志
│   └── AdminAuthInterceptor              # /admin/** Bearer 令牌校验
├── component/
│   ├── IdWorker                          # 雪花 ID（workerId=0, datacenterId=2）
│   └── AdminTokenService                 # HMAC-SHA256 无状态令牌签发/校验
├── controller/
│   ├── StorageController                 # 5 个业务接口
│   └── AdminController                   # 管理接口
├── service/
│   ├── StorageService / Impl             # 上传/下载/预览/删除/元数据
│   ├── StorageValidateService / Impl     # token 校验
│   └── AdminService / Impl               # 概览/分页/授权系统 CRUD/日志
├── mapper/                               # FileMetaMapper / AuthorizedSystemMapper / RequestLogMapper
├── entity/                               # 三张表实体 + entity/admin/* 管理端 VO/DTO
├── exception/GlobalExceptionHandler      # 统一异常处理
└── （DTO/枚举/常量复用 mingyang-file-storage-client 依赖）
```

> 后端通过 Maven 依赖 `top.yms.storage:mingyang-file-storage-client:1.0.0` 复用 `BaseResponse`、`UploadResp`、`DeleteResp`、`FileMetaVo`、`MsgCd`、`StorageConstants`，与客户端共用同一套契约定义。

## 3. 数据模型（沿用旧库三张表）

| 表 | 实体 | 主键策略 | 说明 |
|---|---|---|---|
| `t_file_meta` | `FileMetaEntity` | `@TableId(type = IdType.AUTO)` | `id` 为 MySQL 自增列；`file_id` 是雪花算法生成的 varchar 业务 ID；含 `name,size,type,create_time,md5,other,path,file_id,sys_id` |
| `t_authorized_system` | `AuthorizedSystemEntity` | `AUTO` | `system_id,system_name,auth_token,status,create_time,update_time,auth_expire_time` |
| `t_request_log` | `RequestLogEntity` | `AUTO` | `req_id,req_sys_id,req_path,create_time` |

**关键坑位规避**：`t_file_meta.id` 是自增列，不能套用其它工程全局 `id-type: assign_id`，否则自增主键会被 MyBatis-Plus 雪花 ID 覆盖，破坏与旧数据的兼容；因此实体显式声明 `@TableId(type = IdType.AUTO)`。

## 4. 文件存储实现

- **ID 生成**：`IdWorker` 复用旧版参数 `twepoch=1288834974657L`、`workerId=0`、`datacenterId=2`，保证新旧服务生成的 `file_id` 连续不冲突；`lastTimestamp` 由静态改为实例字段，避免多实例互相干扰。
- **磁盘目录规则**（由 `storage.write-strategy` 控制）：
  - `RING`（默认）：`seqNum` 原子自增对 800 取模 → `hash3/000`~`hash3/799`；
  - `HASH`：`Math.floorMod(filename.hashCode(), 800)` → `hash3/XXX`；
  - `DATE`：按当天日期分级目录 `yyyy/MM/dd`；
  - 最终文件名：`<fileId>_<原始文件名>`，相对路径写入 `t_file_meta.path`。
- **流式落盘 + MD5**：`writeToDisk` 以 8KB 缓冲边读 `MultipartFile.getInputStream()`、边写文件、边更新 `MessageDigest("MD5")`，不将大文件整包读入堆内存；`max-file-size/max-request-size=500MB`。
- **内容类型**：优先取上传 `Content-Type`，否则 `Files.probeContentType`，兜底 `application/octet-stream`；下载/预览解析 `MediaType`，下载附加 `Content-Disposition: attachment`，预览内联返回。
- **元数据与 URL**：`getFileMeta` 用 `BeanUtils.copyProperties` 转 `FileMetaVo` 并补 `absolutePath = basePath + path`；上传返回 `viewUrl = baseUrl + "preview/" + fileId`、`downloadUrl = baseUrl + "download/" + fileId`（`baseUrl` 自动补尾斜杠）。
- **删除**：按 `file_id` 查元数据 → `Files.deleteIfExists` 删磁盘 → `deleteById` 删元数据；文件不存在时返回 `999999`。

## 5. 鉴权设计（两套体系隔离）

### 5.1 业务接口：StorageAuthInterceptor
替代旧版 `AuthenticationFilter`（WebFilter + 静态 `ConcurrentHashMap` + 后台清理线程 + Reactor Context）。新实现为 Spring MVC `HandlerInterceptor` + Servlet 请求作用域 attribute：

1. `OPTIONS` 预检直接放行；
2. `filter.excludePath`（`/file/storage/download/`、`/file/storage/preview/`）前缀免鉴权，日志 `reqSysId=unknown`；
3. 其余请求必须带 `token / sysId / reqId`，缺失 → `400`，`StorageValidateServiceImpl.validate(sysId, token)` 不匹配 → `401`；
4. 校验通过后将 `sysId/reqId` 放入 `request.setAttribute`（Controller 读取 `sysId` 写 `t_file_meta.sys_id`），请求结束自动释放，**无静态 Map、无后台清理线程**；
5. 记 `t_request_log`；日志写失败仅记 error 日志，不影响文件主流程。

> 兼容保留：`StorageValidateServiceImpl` 仅按 `system_id` 查 `auth_token` 比对，**不校验 `status` / `auth_expire_time`**，与旧版行为一致，避免误伤已过期但仍被现有调用方使用的授权（如 A001_DEV）。

### 5.2 管理接口：AdminAuthInterceptor + AdminTokenService
- 账号密码配置在 `admin` 节点（支持 `ADMIN_USERNAME` / `ADMIN_PASSWORD` 覆盖），仅 `/admin/login` 放行；
- 令牌为无状态 HMAC-SHA256 签名：`base64url(username|expireEpochMs) + "." + base64url(HMAC-SHA256(payload, secret))`，默认 24 小时有效，用 `MessageDigest.isEqual` 做常量时间比对；无需 Redis / 会话表；
- 请求头 `Authorization: Bearer <token>`，无效/过期 → `401` 并返回 `{"code":"999999",...}`；`OPTIONS` 放行；
- 管理端查询**不写** `t_request_log`，防止后台轮询污染第三方调用日志。

### 5.3 CORS
`WebMvcConfig` 增加跨域映射并放行 OPTIONS 预检，便于前端从 Vite 开发端口直接请求 API 域名。

## 6. 管理端实现要点（AdminServiceImpl）

- **分页**：因本地 MyBatis-Plus 3.5.16 未含 `PaginationInnerInterceptor` 依赖包，统一采用 `selectCount(qw)` + `qw.last("LIMIT offset, size")` 实现，页大小上限 200；
- **概览 `overview`**：用 `JdbcTemplate` 做聚合统计（总数/总容量/今日新增/按 `sys_id` 分组/按 `type` Top10/近 14 天趋势补齐无上传日期），并返回后端配置 `basePath/baseUrl/writeStrategy/excludePath`；
- **文件列表 `listFiles`**：`keyword` 对 `name/fileId/path/md5` 模糊匹配，支持 `sysId`、日期区间，逐条计算 `exists`（磁盘文件是否仍在）并生成 `previewUrl/downloadUrl`；
- **授权系统 CRUD**：新增校验 `systemId/authToken` 非空与唯一，`status` 默认 `A`、`authExpireTime` 默认 10 年后；更新按非空字段局部更新；
- **日志 `listLogs`**：按 `reqSysId/reqPath/日期` 筛选分页；
- **全局异常**：`MaxUploadSizeExceededException` → `413`、`IllegalArgumentException` → `400` 带消息、其余 `Exception` → `500`，均返回 `BaseResponse`。

## 7. 与旧版/调用方的关系

```
task-view-server (Java8/Boot2) ─┐
mingyang-note-server (Java21/Boot3) ─┼─> mingyang-file-storage-client:1.0.0 ─> /file/storage/** ─> mingyang-file-storage ─> file_storage_test + 磁盘
mingyang-file-storage-view (Vue3) ───┘                                          └> /admin/**（admin 登录态）
```

- 调用方业务代码零改动，仅替换依赖坐标；
- 管理前端通过 `/admin/**` 与业务接口域名访问，开发 `api.filestoragetest.yms.top` → nginx → `127.0.0.1:8005`；生产 `api.filestorage.yms.top` → `127.0.0.1:9005`。

## 8. 验证记录
- JDK 21 编译打包通过（28 个源文件）；
- 业务接口：旧文件 download/元数据读取、upload→preview→download→delete 全链路、鉴权 400/401 通过；异常堆栈确认请求运行于 `java.lang.VirtualThread`；
- 管理接口：admin 登录（错密码拒绝/正确签发）、未登录 401、overview/files/systems/logs 查询与 systems 增改删、CORS 预检 200、业务头访问 `/admin` 返回 401 全部通过；
- 测试产生数据已清理，数据库恢复初始状态。

---

## 9. v2 能力扩展（分片/Range/秒传/回收站/巡检配额/预览）

在 v1 基线上按需求补齐 6 项能力，全部保持存量契约与旧数据兼容。

### 9.1 数据库变更（`docs/sql/upgrade-v2.sql`，幂等）
- `t_file_meta`：`deleted tinyint(1) DEFAULT 0`、`delete_time datetime`、`idx_md5`、`idx_sys_deleted`；
- `t_upload_session`：分片上传会话（session_id/file_name/file_size/chunk_size/total_chunks/md5/status/file_id/sys_id）；
- `t_upload_chunk`：已上传分片（`uk_session_chunk(session_id, chunk_index)` 唯一约束，避免并发丢更新）；
- `t_system_quota`：按 `sys_id` 的 `max_size`、`max_files`、`enabled`（0 表示不限）。

### 9.2 分片上传与断点续传（`ChunkUploadController` / `ChunkUploadServiceImpl`）
- 流程：`init`（按 `fileSize/chunkSize` 算 `totalChunks`，md5 命中秒传返回 `instant=true`）→ `upload`（分片写 `basePath/.upload_tmp/{sessionId}/{index}`，幂等记 `t_upload_chunk`）→ `status`（返回已上传分片序号供前端跳过）→ `complete`（按序合并到临时 `_merged`，调用 `StorageServiceImpl.persistFile` 复用秒传/配额/落盘/元数据，最后清理临时目录与记录）→ `abort`；
- 临时分片隔离在 `.upload_tmp/`，巡检时排除；提供 `cleanupExpiredSessions(hours)` 供后续定时任务清理过期会话。

### 9.3 Range 断点下载
`StorageServiceImpl.fileResponse` 解析 `Range: bytes=start-end / start- / -suffix`，返回 `206 Partial Content` + `Content-Range` + `Accept-Ranges: bytes`，非法范围返回 `416`。
实现要点：用 `RangeInputStream`（`FilterInputStream` 限定读取区间）+ `InputStreamResource` 作为响应体，避免 `ResourceRegion` 在 `application/json` 类型下被 Jackson 误序列化的问题。

### 9.4 MD5 去重秒传
`persistFile` 落盘前后均以 `md5 + size + deleted=0` 查重：命中则删除新落盘文件、直接复用已有 `fileId`（秒传不消耗配额）；`chunk/init` 支持客户端携带 `md5` 在上传前直接命中秒传。

### 9.5 回收站 / 软删除
- 业务 `DELETE /file/storage/delete/{id}` 与管理 `DELETE /admin/files/{fileId}` 均改为软删除（标记 `deleted=1, delete_time=now`，保留磁盘文件）；
- 所有查询（findByFileId / listFiles / overview / 去重 / 巡检 / 配额统计）统一加 `deleted=0`；
- 管理端 `/admin/recycle` 提供列表、恢复、彻底删除（真删磁盘+元数据+缩略图缓存）、清空。

### 9.6 一致性巡检与配额（`AdminServiceImpl`）
- `inspect`：遍历 `basePath` 磁盘文件（排除 `.upload_tmp/`、`.thumb/`）与库内 `path` 集合比对，输出 `missingOnDisk`（库有盘无）、`orphanOnDisk`（盘有库无）、各计数与最多 100 条样例；
- `listQuotas`：配额表 ∪ 文件表 `sys_id`，聚合 deleted=0 的文件数与容量；`saveQuota/deleteQuota` 维护配额；
- `checkQuota`：上传与分片合并写库前按 `sys_id` 校验 `max_size`/`max_files`，超限抛 `IllegalArgumentException` → 400。

### 9.7 在线预览与缩略图（`PreviewServiceImpl`）
- 依赖（均在本地 m2）：`thumbnailator 0.4.8`、`pdfbox 2.0.31`、`tika-core 2.9.2`、`poi-ooxml / poi-scratchpad 5.2.5`；
- 缩略图：图片用 Thumbnailator 缩放、PDF 用 PDFRenderer 渲染首页，结果缓存 `basePath/.thumb/{fileId}_{size}.png`，不支持类型返回 415；
- 文本预览：纯文本直接读前 256KB、PDF 用 PDFTextStripper（前 5 页）、Office 用 POI（docx/xlsx/xls/pptx/doc），截断上限 20000 字，返回 `PreviewTextVo{supported, content, truncated}`；
- `filter.excludePath` 增加 `/file/storage/thumbnail/`、`/file/storage/preview-text/`（与 download/preview 同级免鉴权，便于 `<img src>` 直接加载）。

### 9.8 v2 验证记录
- 后端 45 个源文件编译打包通过；Java 8 SDK 编译运行端到端通过（major 52）；
- 实测：Range 206/416、4 分片上传→断点 status→合并（MD5 与源文件一致）→秒传 instant、软删除→回收站→恢复→彻底删除、PNG 缩略图 200、文本预览、配额超限 400/解除后恢复、CORS 预检与域名链路全部符合预期；测试数据已清理，库恢复 44 文件 / 1475 日志。
