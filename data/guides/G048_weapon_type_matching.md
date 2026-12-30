---
title: 武器类型匹配与专武归属校验
version_from: "1.0"
version_to: null
mentions_versions: ["1.0", "7.3"]
trust_level: 3
entities: ["FURINA", "ZHONGLI", "NEUVILLETTE", "YELAN"]
tags: ["武器类型", "专武", "校验", "单手剑", "长柄武器"]
---
## 五类武器与角色绑定
原神武器分为单手剑、大剑、长柄武器、法器、弓五类，角色只能装备与自身武器类型一致的武器。知识库在 `CharacterFact` 与 `WeaponFact` 中均记录 `weaponType`，`FactCatalog` 加载时会校验角色 `signatureWeapon` 指向的武器必须存在且类型一致，`build_calculator` 计算前也会再次检查类型匹配，不匹配直接报错而非给出错误数值。

## 专武归属速查
静水流涌之辉 → 芙宁娜（单手剑）；贯虹之槊 → 钟离（长柄武器）；万世流涌大典 → 那维莱特（法器）；若水 → 夜兰（弓）；薙草之稻光 → 雷电将军（长柄武器）；千夜浮梦 → 纳西妲（法器）；苍古自由之誓 → 枫原万叶（单手剑）。行秋与班尼特没有官方专武，祭礼剑与磐岩结绿只是常用武器。截至 7.3，上述归属关系保持不变。
