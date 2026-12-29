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
| **W3** | 检索与评测闭环 | 混合检索（pgvector HNSW + token 数组 OR 聚合 + Java 侧 RRF）、`int4range` 版本过滤、60–80 条手写攻略 | 裸 LIMIT 下推、未命中 0 分、强制引用、`Recall@8 ≥ 0.85` 门禁 | ⬜ 下一步 | `mvn -pl kb-eval -am test` 跑出 Recall@8 ≥ 0.85 |
| **W4** | 公网可演示闭环 | 单页前端（零构建静态页）、拒答与 Guardrail、Dockerfile、云 ECS 部署 | 流式前端按 `buf = parts.pop()` 保留不完整 SSE 块；云端模型 + 引用可追溯 | ⬜ 未开始 | 一个能发给朋友的公网链接 |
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

### W3 · 混合检索与评测闭环 ⬜

- **目标**：手写 60–80 条攻略经 `/admin/ingest` 入库，跑出 `Recall@8 ≥ 0.85`。
- **计划新增技术栈**：pgvector HNSW + `search_tokens` GIN + Java 侧 RRF 融合 + `int4range` 版本过滤。
- **架构思路**：
  - **LIMIT 下推**：向量裸 `LIMIT 20`、BM25 裸 `LIMIT 20` 各自召回，Java 侧按返回下标算 `1/(60+rank)`，未命中贡献 0；不套 `ROW_NUMBER()`、不套 `DISTINCT()` 堵死下推。
  - **中文 BM25 修正**：Java 侧 jieba 分好词写入 `search_tokens`，查询侧用数组 token + `plainto_tsquery` + 自定义 `kb_or_agg` OR 聚合，避免 AND 陷阱与 tsquery 注入。
  - **版本过滤不静默丢召回**：pgvector 1.0.0 默认 HNSW 迭代扫描 `relaxed_order`，Hikari `connection-init-sql` 兜底。
  - **强制引用**：回答必须带可追溯来源与版本号，否则拒答。

### W4 · 可演示闭环 ⬜

- **目标**：一个能发给朋友的公网链接。
- **计划新增技术栈**：零构建静态单页（Spring Boot 托管）、Dockerfile、云端 ECS + TLS；生成模型 DeepSeek / 通义千问（OpenAI 兼容），Embedding `bge-m3`（1024 维），可选 `bge-reranker-v2-m3`。
- **架构思路**：SSE 前端保留不完整块 `buf = parts.pop()`，不因单个 chunk 未完整而丢字；拒答与输入安全护栏在 P0 够用版落地。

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
7. **合规边界**：全部手写语料、无爬虫、无 datamined 数据；回答附来源与版本号，无证据则拒答。

---

## 四、技术栈演进表

| 引入阶段 | 技术 / 组件 | 版本 | 用途 |
|---|---|---|---|
| W1 | JDK / Spring Boot / Spring AI | 21 / 4.2.1 / 2.1.1 | 企业级 Java 主线与模型抽象 |
| W1 | PostgreSQL + pgvector + pg_trgm | 17/19 + 1.0.0 | 关系事实 + HNSW 向量 + 全文三合一 |
| W1 | Flyway / JdbcTemplate | Boot BOM | 版本化 DDL / 可控 SQL |
| W1 | jieba-analysis | 1.0.2 | Java 侧中文分词与自定义词典 |
| W1 | JUnit 5 + AssertJ + Golden Set | — | 评测驱动与回归门禁 |
| W2 | Testcontainers | 2.0.5 | 真实 PG 容器 SQL 契约测试 |
| W3 | HNSW + token 数组 OR 聚合 + RRF | 随 PG 1.0.0 | 混合检索与版本区间过滤 |
| W4 | 静态单页 + Dockerfile + ECS | — | 公网可演示闭环 |
| P1 | RabbitMQ + XXL-JOB + ModelGraphAgent | Agent 0.8.1 | 增量管线与图编排 |
| P1.5 | 剧情侧表 DDL | `V018__story_meta.sql` | 叙事时间线、剧透过滤 |
| P2 | OSS / Grafana / OTel / MCP | — | 生产级可观测与生态扩展 |

---

## 五、当前状态与下一步（W2 → W3）

**当前**：W1、W2 代码与语料均已落地，21/21 非 Docker 单测通过；8081 实测 `{"question":"芙宁娜什么元素","version":"7.3"}` 返回 200 及四类 SSE 事件（`version` 必须为两段 `x.y`，如 `7.3`）。

**进入 W3 前收尾**：
1. 提交 Git：W2 代码、9+9 语料、方案修订尚未 commit；确认 `_shots/` 与辅助 HTML 是否入库。
2. 启动 Docker Desktop 后跑 `mvn -B test`，补齐本次未执行的 `SqlContractTest` 容器契约测试。
3. 统一 Golden Set 口径：Q023/Q026（`ascension`）、Q029（`burst`）、Q030（`baseStats`）与 Q027（未指明具体五星武器）超出 `BuildCalculator` 现有「90 级基础面板」口径，W3 评测接线前需修订题目或扩展工具。
4. 重启本地 `KbApplication`，使 `ChatController` 的 400 错误体增强生效。

---

## 六、本地运行与验证

```bash
# 1. 启动本地 PostgreSQL（推荐与契约测试一致；已用 1.0.0-pg19 亦可，同为 pgvector 1.0.0）
docker run -d --name genshin-pg \
  -e POSTGRES_DB=genshin_kb -e POSTGRES_USER=genshin \
  -e POSTGRES_PASSWORD=genshin_dev -p 5432:5432 \
  pgvector/pgvector:1.0.0-pg18

# 2. 全量测试（含 Testcontainers SQL 契约单测，需 Docker 运行）
mvn -B test

# 仅跑非 Docker 单测
mvn -B test '-Dtest=!SqlContractTest' '-Dsurefire.failIfNoSpecifiedTests=false'

# 3. 启动在线服务（端口 8081）
mvn -pl kb-app -am spring-boot:run

# 4. 调接口（version 两段格式 x.y）
curl.exe -X POST "http://localhost:8081/api/v1/chat/stream" \
  -H "Content-Type: application/json; charset=utf-8" \
  -d '{"question":"芙宁娜什么元素","version":"7.3"}'
```

默认数据源：`genshin_kb` / `genshin` / `genshin_dev`，见 `kb-app/src/main/resources/application.yml`。

---

## 七、维护约定

- 每完成一个阶段：更新「阶段总览」状态、「各阶段明细」落地清单、「当前状态与下一步」；有新技术栈时同步补「技术栈演进表」。
- 方案级细节（DDL、SQL、评测题、部署参数）只改 `genshin-agent-kb-architecture.html`，本文件保持阶段账本与导航的简洁。
- 语料与评测答案必须同源：新增或修改 `data/**.json` 后运行 `mvn -B test`，由 `FactCatalogTest` 校验并锁定数值。
