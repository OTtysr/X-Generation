# X 基因标签

统一标签 ID：`xgeneration:x_gene`。这是变种人身份，不是战队阵营；天启和万磁王同样有 X 基因。黑蝠王是异人，不加入。

- Palladium 能力：`data/xgeneration/tags/palladium/powers/x_gene.json`。新角色把能力 ID 加入 `values`；数据包也可追加。只负责分类，不修改原来的能力 JSON。
- NPC：`data/xgeneration/tags/entity_types/x_gene.json`。使用原版实体类型标签，可用 `@e[type=#xgeneration:x_gene]` 筛选 NPC。不要把 `minecraft:player` 加入标签，玩家要按当前能力判断。
- 天启的复制功能可在服务端用 `XGene.copyablePowers(donor)` 取候选。玩家只返回当前持有并带 X 基因标签的能力；实现 `MutantNpc` 的已标记 NPC 可返回自己的先天能力。琴 NPC 的实体 ID 是 `jean_grey`，能力 ID 是 `phoenix`。
- 接口只是筛选，不发放能力、不改变供体状态，也不决定时长与冷却。`/reload` 会刷新标签。
