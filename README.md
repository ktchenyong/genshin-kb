# Genshin Agent KB · 项目说明

> 面向 Java 中高级工程师的「原神」企业级 Agent 知识库学习项目（个人学习、非商业）。
> 核心路线：**评测前置 → 事实/语义双轨 → 版本感知检索 → 可演示闭环 → 分布式演进**。
> 手写语料，无爬虫；精确数值由确定性工具计算，不让 LLM 编造。

## 文档导航

| 文件 | 作用 |
|---|---|
| `genshin-agent-kb-architecture.html` | **唯一维护的架构方案（v5.1，18 节）**：DDL、SQL、评测集、部署、第 18 节剧情扩展 |
| `genshin-kb-code-reading-guide.html` | 代码导读 |
| `genshin-kb-w2-plan.html` | W2 执行计划 |
| `README.md`（本文件） | **阶段账本**：每阶段目标、新增技术栈、架构思路与当前状态，随阶段推进持续更新 |

---

## 一、阶段总览

| 阶段 | 阶段目标 | 本阶段新增技术栈 | 核心架构思路 | 状态 | 可演示产出 |
|---|---|---|---|---|---|
| **W1** | 跑通骨架与「尺子」 | JDK 21、Spring Boot 4.2.1、Spring AI 2.1.1、PostgreSQL + pgvector 1.0.0、Flyway、JdbcTemplate、`jieba-analysis`、JUnit 5 + AssertJ、50 条 Golden Set | 单模块起步、事实/语义双轨、版本整数统一编码、评测前置 | ✅ 已完成 | `POST /api/v1/chat/stream` 能答「芙宁娜什么元素」，SSE 四类事件齐全 |
| **W2** | 事实层与 SQL 契约排除隐藏坑 | `FactCatalog` 严格校验、Testcontainers 2.0.5、9 角色 + 9 武器手写 JSON | 确定性工具优先于检索、版本区间过滤、中文 BM25 与 HNSW 下推契约前置验证 | ✅ 已完成 | 数值题 100% 准确；检索链路 3 个隐藏坑在 W3 前排除 |
| **W3** | 检索与评测闭环 | 混合检索（pgvector HNSW + token 数组 OR 聚合 + Java 侧 RRF）、`int4range` 版本过滤、72 条手写攻略、Ollama bge-m3、Testcontainers 容器集成 | 裸 LIMIT 下推、未命中 0 分、强制引用与拒答、`Recall@8 ≥ 0.85` 门禁 | ✅ 已完成（待用户核准攻略） | `mvn -pl kb-eval -am test` 跑出 Recall@8 = 1.000 (18/18)、MRR = 1.000 |
| **W4** | 公网可演示闭环 | 单页前端（零构建静态页）、Dockerfile、安全护栏（管理令牌 + 限流 + 统一异常）、无 LLM 集成测试、W4 评测门禁 | 流式前端按 `buf = parts.pop()` 保留不完整 SSE 块；管理端点 fail-closed、引用有效率达门禁；云端模型 + 引用可追溯 | ✅ 已完成（待用户上云验证） | `http://localhost:8081/` 单页流式问答；镜像就绪，一个能发给朋友的公网链接 |
| **P1（W5–W8）** | 分布式与 Agent 编排 | RabbitMQ + XXL-JOB、Spring AI Agent 0.8.1 `ModelGraphAgent`、Actuator/Micrometer、剧情侧表 | 分片并行 embedding、manual ack + 幂等 + DLQ、Checkpoint 与 HITL；`AgentPort` 隔离演进风险 | ⬜ 按需启动 | 增量更新管线 + 剧情文本接入（P1.5） |
| **P2（W9+）** | 生产级打磨 | 蓝绿索引切换、OSS、Grafana/OTel、压测、MCP Server、A2A、多模态 | 以真实用户量与岗位要求为触发信号，不提前炫技 | ⬜ 未启动 | 生产可观测与扩展能力 |

---

## 二、各阶段明细

### W1 · 骨架、数据建模与评测前置 ✅

- **目标**：用最小可运行骨架把「数据库 + 分词 + 版本 + 接口 + 评测集」跑通，先有尺子再补语料。
- **新增技术栈**：
  - `JDK 21` + `Spring Boot 4.2.1` + `Spring AI 2.1.1`（`spring.ai.model.embedding: ollama` 显式声明）
  - `PostgreSQL 17/19 + pgvector 1.0.0 + pg_trgm`（唯一新增中间件，关系事实 / 向量 / 全文收敛到一个库）
  - `Flyway` 管理 `V001__init.sql`（7 张表）、`JdbcTemplate`（不用 JPA 黑盒）
  - `com.huaban:jieba-analysis:1.0.2` + 自定义词典 `dict/genshin.dict` 与停用词
  - `JUnit 5 + AssertJ`；50 条 Golden Set（`kb-eval/src/main/resources/golden-set.jsonl`）
- **架构思路**：
  - **3 模块工程骨架**：`kb-app`（8081，在线服务 + 共享内核）、`kb-ingest`（P1 ETL/MQ）、`kb-eval`（Golden Set 评测）；砍掉 9 模块过度拆分。
  - **事实/语义双轨**：角色/武器等结构化事实走 JSON + 确定性工具，攻略文本走 RAG。
  - **版本整数统一编码**：`VersionCodec.toNum()` 换算 `major * 100 + minor`（`7.3 → 703`），全项目唯一入口，拒绝 `"7"`、`""`、`"v7.3"`、`"7.3.1"`；避免字符串字典序把 `10.0` 排在 `7.3` 前。
  - **评测驱动**：W1 半天手写 50 条 Golden Set，后续每阶段都用同一把尺子回归。
- **落地清单**：`V001__init.sql` 7 表、`VersionCodec`、`ChineseTokenizer`、`ChatController` SSE 四类事件、`ChatService`、`IndexingService` 同步入库骨架、`AdminController`、`GoldenSetRunner`、`golden-set.jsonl`（50 条）。

### W2 · 手写事实语料与确定性工具 ✅

- **目标**：把精确事实与数值从模型手里拿走，由确定性工具 100% 准确回答，并提前验证 W3 检索会踩的 SQL 坑。
- **新增技术栈**：
  - `data/characters/*.json`（9 个角色）+ `data/weapons/*.json`（9 把武器），与 Golden Set 的 9 个 `expectEntity` 对齐
  - `FactCatalog` 严格校验加载器（拒绝未知字段、重复 code、别名冲突、版本区间倒置、数值越界、专武缺失/类型不匹配）
  - `Testcontainers 2.0.5`（`testcontainers-bom` + `testcontainers-junit-jupiter` + `testcontainers-postgresql`），固定镜像 `pgvector/pgvector:1.0.0-pg18`
- **架构思路**：
  - **确定性优先**：`entity_lookup` 优先查 `game_entity.aliases`（GIN）+ 版本区间，DB 不可用降级手写 T0 目录；`build_calculator` 纯 Java 计算「角色白值 + 武器白值 + 副属性」，输出 `basis` 计算依据，不含圣遗物与战斗内增益。
  - **W2 末尾前置 SQL 契约单测**：10 条假 chunk 验证 `hnsw.iterative_scan = relaxed_order`、`version_range @> :q`（含 `version_to IS NULL` 与 `7.4` 不失效）、`kb_or_agg` 特殊字符免疫、`createArrayOf("text", ...)` 绑定、`EXPLAIN ANALYZE` 裸 LIMIT vs `ROW_NUMBER()` 计划对比。
  - **容器装配冒烟测试**：`ApplicationContextRunner` 走真实 Spring 构造函数选择，补上 `standaloneSetup` 绕过 DI 的盲区。
- **落地清单**：`fact/` 4 类、`domain/EntityLookupService`、`domain/BuildCalculator`、`RuleBasedAgentPort` 挂载两工具、`SqlContractTest`、`SpringWiringSmokeTest`、`FactCatalogTest` 锁定数值答案。

### W3 · 混合检索与评测闭环 ✅

- **目标**：手写 72 条攻略 + 9 角色 + 9 武器共 90 份语料经 `/admin/ingest` 入库，跑出 `Recall@8 ≥ 0.85`。
- **新增技术栈**：
  - `EmbeddingPort`（1024 维）双实现：`OllamaEmbeddingService`（`/api/embed` + `bge-m3`，生产默认）与 `TokenHashEmbedding`（确定性测试向量，仅单测/离线评测，通过 `KB_EMBEDDING_PROVIDER=token-hash` 切换）
  - `GuideCatalog` 攻略 front matter 严格解析器（版本区间、mentions_versions、trust_level、chunks 切分与字数校验）
  - `Testcontainers` 容器集成测试（真实 PG + pgvector 1.0 灌入全部 90 份语料）
- **架构思路**：
  - **LIMIT 下推**：`HybridSearchService` 向量裸 `LIMIT 20`、BM25 裸 `LIMIT 20` 各自召回，`RrfFusion` 按返回下标算 `1/(60+rank)`，未命中贡献 0；不套 `ROW_NUMBER()`、不套 `DISTINCT()` 堵死下推。
  - **中文 BM25 修正**：Java 侧 jieba 分好词写入 `search_tokens`，查询侧用 `createArrayOf("text", ...)` + `plainto_tsquery` + 自定义 `kb_or_agg` OR 聚合，避免 AND 陷阱与 tsquery 注入。
  - **版本分支**：当前版本用 `version_range @> :q`；跨版本对比由确定性正则抽取两个版本号，走 `mentions_versions @> ARRAY[:v1,:v2]::text[]`，不混用单点过滤。
  - **强制引用与拒答**：`RuleBasedAgentPort` 先确定性工具、再混合检索，输出带来源标题与版本的引用；未公布/测试服/自动化脚本显式拒答；`ChatController` SSE `citation` 事件输出真实引用列表。
  - **评测门禁**：`GoldenSetEvaluatorTest` 逐题按 `expectVersion` 跑 50 条 Golden Set，10 道 NUMERIC 题全部补齐 `expectValue` 与手写 JSON 同源；实测 Recall@8 = 1.000 (18/18)、MRR = 1.000、FACT 15/15、NUMERIC 10/10、REFUSAL 7/7。
- **落地清单**：`data/guides/G001–G072.md`、`guide/` 解析包、`retrieval/`（EmbeddingPort / Ollama / TokenHash / HybridSearchService / RrfFusion）、`IndexingService` 真实入库、`RuleBasedAgentPort` 检索与拒答、`GoldenSetEvaluatorTest`。

### W4 · 可演示闭环 ✅

- **目标**：一个能发给朋友的公网链接。
- **新增技术栈**：零构建静态单页（Spring Boot 托管）、多阶段 Dockerfile + `.dockerignore` + `docker-compose.yml`、`OncePerRequestFilter` 安全护栏、`@RestControllerAdvice` 统一异常；云端部署用阿里云百炼 `text-embedding-v4`（OpenAI 兼容、1024 维，密钥环境变量 `QWEN-EMBEDING-KEY`），不引入生成 LLM；本地仍保留 Ollama `bge-m3` 与 `token-hash` 两种实现。
- **架构思路**：
  - **SSE 前端正确性**：`buf = parts.pop()` 保留不完整事件块，同时处理 `meta/delta/citation/done`，`if (!res.ok)` 读后端 `{"error":...}`，`try/catch` + `AbortController` 兜住断网与主动停止；引用用 DOM `textContent` 追加，页面内联 CSP 收紧外链与连接范围。
  - **P0 够用版安全**：`/api/v1/admin/**` 要求 Bearer Token 或 `X-Admin-Token`（`KB_ADMIN_TOKEN` 未配置时 fail-closed，不裸奔公网）；`/api/v1/chat/stream` 每客户端 30 req/min 滑动窗口限流（`KB_RATE_LIMIT_PER_MINUTE`）、问题长度 ≤ 500、统一安全响应头、未预期异常只记日志不泄露堆栈。限流为单实例内存态，P1 多副本上移到网关/Redis。
  - **评测门禁扩展**：`GoldenSetEvaluator` 共用评分核心新增引用有效率（`CITATION ≥ 0.90`，检索题要求引用源文件命中 top8 可追溯）与端到端 P95 延迟观测；W4 无 LLM 集成测试验证工具调用序列与拒答分支。
- **落地清单**：`static/index.html`、`Dockerfile`、`.dockerignore`、`ApiGuardFilter`、`ApiExceptionHandler`、`ChatService` 输入长度校验、`AgentPortIntegrationTest`、`ApiGuardFilterTest`、评测报告扩展。

### P1 / P2 · 有明确信号再做 ⬜

- **P1（W5–W8）**：`kb-ingest` 独立部署；XXL-JOB 定时/手动触发增量重建，RabbitMQ 按 source/实体分片并行 embedding，manual ack + 消费幂等 + 重试 + DLQ；Spring AI Agent 0.8.1 `ModelGraphAgent` 经 `AgentPort` 接入（可随时回退）；攻略扩到 300–500 条、角色 20–30 个、Golden Set 200 条；Actuator + Micrometer；**P1.5 剧情文本接入**（`story_chapter` / `story_chunk_meta` 侧表 + 剧透过滤，主干零改动，见方案 §18）。
- **P2（W9+）**：蓝绿索引切换、OSS、Grafana/OTel、压测调优、MCP Server、A2A、多模态。

---

## 三、贯穿全案的架构决策

1. **事实/语义双轨，数值不让 LLM 算**：角色面板与机制走确定性工具，攻略文本走检索增强，两者在 Agent 层统一编排并附引用。
2. **版本是区间不是标签**：`version_from/to` + `version_range INT4RANGE GENERATED ALWAYS ... [)` + `mentions_versions`，`versionTo = null` 表示至今有效；跨版本问题按题覆盖。
3. **评测先于实现**：Golden Set 与手写 JSON 同源，数值题由 `FactCatalogTest` 锁定期望值，改语料若破坏答案立即失败。
4. **中文检索不依赖 PG 中文插件**：不装 zhparser/pgroonga（Windows 编译折磨），Java 侧分词写库，PG 只做 token 数组 + tsvector 计算。
5. **宁可显式报错，不静默降级**：三段版本号、武器类型不匹配、非 90 级白值、数据库不可用降级——都明确记录或拒绝，不悄悄返回残缺答案。
6. **先同步、后分布式**：P0 150–200 chunk 由 `kb-app` 同步入库几十秒完成；MQ/XXL-JOB 是存量复利，留到 P1 真正需要增量更新时接管。
7. **SQL 执行分层（Mapper/Repository）**：`web → service/domain → domain/repository 接口 → infra/persistence Jdbc*Repository → PostgreSQL`，SQL 只允许出现在 `infra/persistence`。不套 JPA / VectorStore 是为了守住 HNSW 裸 `LIMIT` 下推与 PG 数组绑定，不是不分层的理由；PG 类型适配在持久层，RRF/版本/事务在 Service。
8. **合规边界**：全部手写语料、无爬虫、无 datamined 数据；回答附来源与版本号，无证据则拒答。

---

## 四、技术栈演进表

| 引入阶段 | 技术 / 组件 | 版本 | 用途 |
|---|---|---|---|
| W1 | JDK / Spring Boot / Spring AI | 21 / 4.2.1 / 2.1.1 | 企业级 Java 主线与模型抽象 |
| W1 | PostgreSQL + pgvector + pg_trgm | 17/19 + 1.0.0 | 关系事实 + HNSW 向量 + 全文三合一 |
| W1 | Flyway / JdbcTemplate + Repository 分层 | Boot BOM | 版本化 DDL / PG 原生 SQL 唯一落点 `infra/persistence` |
| W1 | jieba-analysis | 1.0.2 | Java 侧中文分词与自定义词典 |
| W1 | JUnit 5 + AssertJ + Golden Set | — | 评测驱动与回归门禁 |
| W2 | Testcontainers | 2.0.5 | 真实 PG 容器 SQL 契约测试 |
| W3 | HNSW + token 数组 OR 聚合 + RRF | 随 PG 1.0.0 | 混合检索与版本区间过滤 |
| W3 | Ollama `/api/embed` + bge-m3 | 1024 维 | 本地向量化；`KB_EMBEDDING_PROVIDER=token-hash` 为离线测试向量 |
| W4 | 百炼 `text-embedding-v4`（OpenAI 兼容） | 1024 维（默认） | 云端部署向量化，密钥 `QWEN-EMBEDING-KEY`；单次最多 10 条自动分批 |
| W4 | 静态单页 + Dockerfile + 管理令牌/限流 + ECS | — | 公网可演示闭环与 P0 安全护栏 |
| P1 | RabbitMQ + XXL-JOB + ModelGraphAgent | Agent 0.8.1 | 增量管线与图编排 |
| P1.5 | 剧情侧表 DDL | `V018__story_meta.sql` | 叙事时间线、剧透过滤 |
| P2 | OSS / Grafana / OTel / MCP | — | 生产级可观测与生态扩展 |

---

## 五、当前状态与下一步（W4 → 上云验证）

**当前**：P0（W1–W4）代码全部落地。W1–W3 的 9+9 事实 JSON、72 条攻略 Markdown、Repository 分层、HikariCP 参数、CI 门禁与 bge-m3 真实向量复核均已验收：Recall@8 = 1.000 (18/18)、MRR = 1.000、FACT 15/15、NUMERIC 10/10、REFUSAL 7/7；W4 补齐 `static/index.html` 单页流式前端、Dockerfile、`.dockerignore`、管理令牌与限流护栏、统一异常出口、无 LLM 集成测试与引用有效率门禁。W2 改动已提交 Git（`fd5c657`），W3 与 W4 待提交。

**下一步（本地与云端验证）**：
1. **本地回归**：`mvn -B test`，再 `mvn -pl kb-eval -am test '-Dtest=RealVectorEvaluatorTest' '-Dkb.eval.real=true' '-Dsurefire.failIfNoSpecifiedTests=false'` 复核 bge-m3 指标与新增 `CITATION ≥ 0.90` 门禁。
2. **本地单页体验**：带 `KB_ADMIN_TOKEN` 启动 `kb-app`，先带令牌调 `/api/v1/admin/ingest`（若库内已有 162 chunk 可跳过），再打开 `http://localhost:8081/` 提问，观察流式回答与引用区。
3. **镜像与上云**：单机 2核2G ECS 用 `docker compose up -d --build`（详见「七、云端单机部署」），PG + kb-app 同机、Embedding 走阿里云百炼 `text-embedding-v4`，仅暴露 8081 由反代接 80/443 + TLS。
4. **上云后必做**：首次用云端 embedding 入库前先清库，灌完后复跑 `RealVectorEvaluatorTest`（`KB_EMBEDDING_PROVIDER=qwen`）；`/api/v1/admin/**` 不得公网裸奔；安全组只开放 443（调试用 8081 用完即关）。
5. **内容核准**：`data/guides/G001–G072.md` 仍为起草稿，重点核对跨版本对比表述（不编造未公布改动）。

---

## 六、本地运行与验证

```bash
# 1. 启动本地 PostgreSQL（推荐与契约测试一致；已用 1.0.0-pg19 亦可，同为 pgvector 1.0.0）
docker run -d --name genshin-pg \
  -e POSTGRES_DB=genshin_kb -e POSTGRES_USER=genshin \
  -e POSTGRES_PASSWORD=genshin_dev -p 5432:5432 \
  pgvector/pgvector:1.0.0-pg18

# 2. 全量测试（含 Testcontainers SQL 契约、W3 容器集成与 50 题评测门禁，需 Docker 运行）
mvn -B test
mvn -pl kb-eval -am test

# 2b. 用本地真实库 + Ollama bge-m3 复核 50 题指标（需已执行 /admin/ingest 且 Ollama 已拉 bge-m3）
mvn -pl kb-eval -am test '-Dtest=RealVectorEvaluatorTest' '-Dkb.eval.real=true' '-Dsurefire.failIfNoSpecifiedTests=false'

# 仅跑非 Docker 单测
mvn -B test '-Dtest=!SqlContractTest,!HybridSearchIntegrationTest,!GoldenSetEvaluatorTest' \
  '-Dsurefire.failIfNoSpecifiedTests=false'

# 3. 拉生产 Embedding 模型（本机 Ollama 默认只有 qwen2.5:14b）
ollama pull bge-m3

# 4. 启动在线服务（端口 8081）；管理端点必须配置令牌，未配置时 fail-closed
# KB_EMBEDDING_PROVIDER=token-hash 可在无 bge-m3 时切确定性测试向量体验
KB_ADMIN_TOKEN=local-dev-token mvn -pl kb-app spring-boot:run

# 5. 同步入库 90 份语料（按 source_file 幂等替换，content_hash 脏检查）
curl.exe -X POST "http://localhost:8081/api/v1/admin/ingest" `
  -H "X-Admin-Token: local-dev-token"

# 6. 打开单页 Demo（SSE 流式回答 + 引用区）
# http://localhost:8081/

# 6. 调接口（version 两段格式 x.y），观察 citation 事件中的来源与版本
curl.exe -X POST "http://localhost:8081/api/v1/chat/stream" \
  -H "Content-Type: application/json; charset=utf-8" \
  -d '{"question":"芙宁娜几命质变？","version":"7.3"}'
```

默认数据源：`genshin_kb` / `genshin` / `genshin_dev`，见 `kb-app/src/main/resources/application.yml`。
连接池为 HikariCP（`maximum-pool-size=20`、`minimum-idle=5`、`connection-timeout=3s`、`leak-detection-threshold=5s`，`connection-init-sql` 固定 `SET hnsw.iterative_scan = relaxed_order`）；高并发时优先调模型调用限流与缓存，不要盲目放大连接池。

---

## 七、云端单机部署（2核2G ECS，W4 最终方案）

单机 Docker Compose 跑 `genshin-pg` + `genshin-kb:0.1`，Embedding 调用阿里云百炼 `text-embedding-v4`（1024 维，默认），**不跑本地 Ollama、不引入生成 LLM**。2核2G 内存预算：PG `mem_limit: 500m`（`shared_buffers=64MB`, `max_connections=30`）+ kb-app `mem_limit: 1000m`（`JAVA_OPTS=-Xmx640m`），留余量给系统与 Docker。

```bash
# 1. 阿里云百炼控制台创建 API Key，ECS 安全组只放 80/443（调试临时开 8081）
# 宿主机/.env 用下划线名 QWEN_EMBEDING_KEY（bash export 与 Compose 插值均合法）
export QWEN_EMBEDING_KEY="sk-..."       # 不写入文件时用此方式
cp .env.example .env
# 或直接在 .env 中写 QWEN_EMBEDING_KEY=sk-...，并填 PG_PASSWORD / KB_ADMIN_TOKEN（.env 已 gitignore）
docker compose up -d --build

# 2. 首次入库（云端 embedding 与本地 bge-m3 向量分布不同，必须先清库）
docker compose exec genshin-pg psql -U genshin -d genshin_kb \
  -c "TRUNCATE TABLE knowledge_chunk, knowledge_entry RESTART IDENTITY; TRUNCATE TABLE ingest_job;"
curl.exe -X POST "http://<ECS公网IP>:8081/api/v1/admin/ingest" -H "X-Admin-Token: <KB_ADMIN_TOKEN>"

# 3. 复跑真实向量门禁（确认 162 chunk + Recall@8 / CITATION 均达标）
KB_EMBEDDING_PROVIDER=qwen SPRING_DATASOURCE_PASSWORD=<PG_PASSWORD> \
mvn -pl kb-eval -am test '-Dtest=RealVectorEvaluatorTest' '-Dkb.eval.real=true' '-Dsurefire.failIfNoSpecifiedTests=false'
```

要点：宿主机与 `.env` 使用**下划线名 `QWEN_EMBEDING_KEY`**（bash `export` 与 Compose `${...}` 插值都只接受合法标识符；含连字符的 `QWEN-EMBEDING-KEY` 会被 bash 拒绝、被 Compose 误解析为默认值 `EMBEDING-KEY`），由 `docker-compose.yml` 显式映射为容器内的 `QWEN-EMBEDING-KEY`，Java 侧 `QwenEmbeddingService` 读取名不变，缺失时 compose 直接 fail-fast。PG 5432 **不映射宿主机端口**；PG18+ 卷挂载点必须为 `/var/lib/postgresql`（非旧的 `/var/lib/postgresql/data`）；本机保留 `KB_EMBEDDING_PROVIDER=ollama` 默认，不影响本地 bge-m3 数据与评测基线。

## 八、维护约定

- 每完成一个阶段：更新「阶段总览」状态、「各阶段明细」落地清单、「当前状态与下一步」；有新技术栈时同步补「技术栈演进表」。
- 方案级细节（DDL、SQL、评测题、部署参数）只改 `genshin-agent-kb-architecture.html`，本文件保持阶段账本与导航的简洁。
- 语料与评测答案必须同源：新增或修改 `data/**.json` 后运行 `mvn -B test`，由 `FactCatalogTest` 校验并锁定数值。
