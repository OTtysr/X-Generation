# 有翼角色接入 / Integrating a winged character

适用 X-Generation 的 Forge 1.20.1 玩家能力。天使是已实际接入的例子；下面的 `example:winged_scout` 只是占位符，没有新增角色或权能。此框架复用玩家移动，不是任意生物或载具的飞行 API。

**Common setup (both sides).** Create one immutable profile, give it a stable, fully namespaced ID, and bind a real, synchronized source of ownership. The profile ID and the power ID can differ.

```java
// Common initialization, once on each side; not inside a tick or render callback.
ResourceLocation profileId = ResourceLocation.fromNamespaceAndPath("example", "winged_scout");
ResourceLocation powerId = ResourceLocation.fromNamespaceAndPath("example", "scout_wings");
FlightProfile flight = FlightProfile.angel().derive(profileId).build();
FlightRegistry.registerPower(100, flight, powerId);
```

上述代码不会给玩家发放权能，也不会创建基因、物品或配方。先在自己的模块里定义并按正常流程发放这个 Palladium power；框架只认当前实际持有且已载入的权能。没有 Palladium 权能时，用 `FlightRegistry.registerProvider(priority, flight, ownershipPredicate)` **替代**上例最后一行。谓词在逻辑服务端和客户端都能读到同一身份（含旁观玩家所需的同步）；不要读本机按键、按玩家名字猜、或在渲染回调里授权。多个匹配项中优先级高者优先，不要依赖相同优先级解决角色冲突。同一个 profile ID 不要对应两套参数。

**Physics / 参数。** To inherit the player-approved Angel handling unchanged, leave the derived builder alone. Derivation copies every tuning field; the new ID does not register a character, change the original, or grant flight. To create an intentionally different feel, change just the derived builder (e.g. `.cruiseSpeed(...)` or `.steering(...)`), then test it as a distinct profile. Do not copy or patch the solver. Speed is in blocks per 20 Hz tick, not blocks/s; `steering` takes degrees/tick, passive drag and powered assist. Keep sprint and dive headroom; copy the full preset rather than reconstructing it from defaults. 通常维持 0 < 失速阈值 ≤ 最低滑翔速度 < 巡航速度 < 俯冲上限；旧字段 `stallToHover` 不是开启免费自动悬停的开关。调整镜头与调整物理不是一回事：J 是镜头表现选项，不是第二套动力学。

**Client-only presentation / 客户端外观。** No visual registration is required: a new profile gets the shared humanoid airborne pose and gait stabilization, with **no attachment**. For different wings, install their own model/materials from client setup; do not import client-only classes in common initializers.

```java
// Client setup only. ScoutWings is your renderer implementing FlightVisuals.Attachment.
FlightVisuals.register(profileId, FlightVisuals.HUMANOID, new ScoutWings());
```

`FlightVisuals.Frame` exposes the player, profile, flight snapshot and partial tick. Use `FlightVisuals.BodyRig.NONE` when another system owns the whole pose; use `FlightVisuals.Attachment.NONE` for no mesh. To intentionally reuse the exact segmented feather mesh/UVs with your *own* texture, use `FlightVisuals.segmentedFeathers(textureId)`. 不要把其他角色的纹理当默认材质；展示注册一次，不能用同一 ID 反复覆盖。

**Networking / 联机。** Use the existing v2 `xgeneration:aero_flight` channel. Both sides need the same definitions; the existing packet synchronizes pose, **not** a profile definition or grant of permission. The server resolves entitlement and validates snapshots against that character's profile. No new packet or per-character protocol ID is needed. Do not accept a client-supplied identity as proof. 旁观、乘车、鞘翅、原版创造飞行或 Palladium 正在使用其原生飞行类型时，不抢移动控制；有能力不等于当前正在接管移动。

**验收 / Acceptance checklist**

1. Same inputs and initial state: compare the original Angel and Archangel tick traces against the accepted build; position/velocity, orientation, state and camera targets must not drift. Driving identical input through an unmodified derived profile should also yield identical results.
2. Positive and negative ownership cases: injection/activation, removal/switch, reconnect/tracking and an unrelated player. Verify granting the new power does not grant Angel and that losing it restores vanilla movement.
3. Third profile: change a parameter in the derived profile, prove only it changes; verify unauthorized snapshots cannot authorize flight, that per-profile limits apply, and that default presentation draws no Angel feathers. Check first person, third person, moving observer, landing and vanilla movement exclusions on a client separately.
4. Build a clean reobfuscated product before injecting QA; run the dedicated-server Forge tests and compare the production mixin descriptors. Do not replace the user’s current launcher JAR or save as part of these tests.

**References in this checkout:** [FlightProfile](../src/main/java/dev/xgeneration/flight/FlightProfile.java) · [registry/ownership](../src/main/java/dev/xgeneration/flight/FlightRegistry.java) · [Angel integration](../src/main/java/dev/xgeneration/flight/AngelFlightGene.java) · [visual API](../src/main/java/dev/xgeneration/flight/client/FlightVisuals.java) · [network validation](../src/main/java/dev/xgeneration/flight/ServerFlightRelay.java). Accepted baseline (pre-refactor): SHA-256 `25CDAC75F733D675F6E8315FA93F2467A2C0B7B6F905A571C37883247B822E1E`.
