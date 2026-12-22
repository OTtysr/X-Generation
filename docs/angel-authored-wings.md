# Angel 白羽挂件：美术资源与运行时 / Authored Angel wings

此文只适用于普通天使的白羽外观。大天使仍走原有金属翼；其他飞行角色不会自动获得这套翅膀。要接入其他角色的飞行能力，见 [有翼角色接入指南](winged-flight-integration.md)。

## 美术源与更新 / Source of truth

Blockbench master: `angel_wings.bbmodel`; accompanying author notes: `rig_mapping.md`. Current source: `D:\Blockbench模型\AngelWings\delivery`. The runtime uses **three exports** from the same delivery:

| Export | Path below `src/main/resources/assets/xgeneration/` | Source SHA-256 |
| --- | --- | --- |
| Geometry | `geo/entity/angel_wings.geo.json` | `CDD449E50FD1639F9B69A8869968475C2F8BDD3E421B2ABFA9BFED2EFEE79B4F` |
| Animation | `animations/angel/angel_wings.animation.json` | `3D2936A43392932D50A10BA5AE97473760E32B55D36D053B97E5353CCA4640FA` |
| Atlas | `textures/entity/angel/angel_wings.png` | `CC80DF683E8B4D56BA30DC9B4E24547B425A7345AABD9E72359F2D0DD7E89119` |

The current model has 35 bones under the `body_mount` root, 178 cubes, a 128×128 atlas, and 15 clips / 26,826 authored rotation keys. Treat the model, clips and atlas as one versioned set. Do not substitute the generic feather texture, bake a static wing position, smooth intentional pixel edges, rename bones in just one export, or include the editor/authoring scripts in the game JAR.

## 运行时 / Runtime

客户端入口 [FlightVisuals](../src/main/java/dev/xgeneration/flight/client/FlightVisuals.java) 只对 `xgeneration:angel` 注册 [AuthoredAngelWings](../src/main/java/dev/xgeneration/flight/client/AuthoredAngelWings.java)。挂件从几何 JSON 烘焙骨树与六面 UV，接受 [AngelWingAnimation](../src/main/java/dev/xgeneration/flight/client/AngelWingAnimation.java) 对原动画 JSON 的逐骨采样，并跟随玩家躯干绘制一次。身体和镜头方向仍由原系统负责。金属翼继续使用原来的 `segmentedFeathers(metal_feather.png)`，不共享天使动画状态。

Each player/profile has its own animation clock in [FlightVisualInstances](../src/main/java/dev/xgeneration/flight/client/FlightVisualInstances.java). Player tick and render partial tick drive the authored clips, including for observers. Geometry and animations load on client resource reload, not per draw. If geometry/atlas is unavailable or the animator has no playable library the attachment can use the old white wings; a failed animation reload retains the last valid animation library. A non-crashing fallback alone is **not** evidence that the new artwork rendered.

原动画名：`idle_folded`, `takeoff`, `hover`, `powered_flight`, `climb`, `glide`, `sprint_flight`, `bank_left`, `bank_right`, `dive`, `pull_up`, `brake`, `stall`, `landing`, `burst`。替换资源时核对骨名、枢轴、父子层级、UV、转轴、时长、循环及结束保持，避免新挂件与旧挂件叠画。

## 验收 / Validation

1. Open the source in Blockbench; inspect the folded rest pose and both asymmetric bank clips. Hash all three direct exports against JAR entries, and resolve every animated bone in the geometry.
2. Exercise clips through the **attachment**, not just the standalone JSON parser. Check seams and mounting on both player skins, left/right banking, touchdown/relaunch, switching player/profile/world and resource reload. Never apply the player's body rotation twice.
3. Verify that ordinary Angel selects the authored attachment, Archangel stays metal, and the unregistered presentation still has no wing mesh. Loading client render types on a dedicated server is a regression.
4. Compare accepted movement/camera/network classes against the reusable 4DCCF092… build. Preserve the separate 25CDAC75… player-accepted handling reference. Build to a fresh directory first; do not overwrite a live launcher package.
