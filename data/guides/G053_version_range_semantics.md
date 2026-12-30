---
title: 版本区间语义：version_from、version_to 与 mentions_versions
version_from: "1.0"
version_to: null
mentions_versions: ["1.0", "4.0", "7.3"]
trust_level: 3
entities: ["FURINA", "ZHONGLI"]
tags: ["版本区间", "version_to", "mentions_versions", "知识建模"]
---
## 三个字段各管一件事
知识库中每篇攻略的元数据区分三个字段：`version_from` 是知识**生效**版本，`version_to` 是知识**失效**版本（写 null 表示至今有效，不是「文中提到的最高版本」），`mentions_versions` 记录正文提到的所有版本，专供跨版本对比题检索。数据库生成列 `version_range` 采用右开区间 `[version_from_num, version_to_num + 1)`，当前版本查询用 `version_range @> :q` 判断区间重叠。

## 为什么不能把 7.3 写进 version_to
若把「7.3」误写进 `version_to`，则上界为 703；7.4 上线后查询 `:q = 704`，这篇讲 7.3 当前状态的攻略会被判为过期而检索不到答案，本质是把「等值过滤」的旧错误搬到了区间上界。正确写法是 `version_to = null`，同时把 "7.3" 放进 `mentions_versions`。版本号经 `VersionCodec.toNum()` 统一换算为 `major * 100 + minor`（7.3 → 703），只接受两段格式。
