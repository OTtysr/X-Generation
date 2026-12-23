# 普通白翼天使：翼击战斗 / White-wing Angel combat

仅为普通白翼天使添加战斗动作。大天使的金属翼、其他英雄和当前玩家的存档不属于本改动。普通飞行模型与原有 15 段动作保持原样；新动作是独立的短时叠加，不是重做飞行。

## 操作与边界 / Controls

- **空手按住攻击键（默认左键）反复左右翼交替轻击。** 每次间隔至少 12 刻（0.6 秒），第 4 刻扇出（射程 3.5 格、前向 55° 扇区，最多命中 4 个目标），近敌受到 2 点轻伤、击退与短暂减速。每次服务端确认的攻击交替触发左翼 / 右翼独立水平前后挥击（另一侧翅膀保持原本飞行/待机姿态），松开不再起下一击，已起手动作会收完。
- **空手地面按使用键（默认右键）触发双翼重击（`HEAVY_SLASH`）。** 冷却 36 刻（1.8 秒），总时长 22 刻，第 11 刻结算（射程 5.2 格、前向 75° 扇区，最多命中 8 个目标，5.5 点伤害、强击退与 22 刻缓慢 II），不位移；按住不连发，需松开后重新按下，仅地面可触发。
- **空手空中按住使用键（默认右键）蓄力；松开朝当时的准星冲刺。** 在任意浮空/飞行状态下均可触发（不限于自由俯冲），也不追踪目标。轻点约 11.0 格，蓄满 16 刻（0.8 秒）约 22.5 格；蓄力期间仅在身周显示 3 条流线型 3D 螺旋风带（左键轻击与地面右键重击无多余特效）。碰上方块或第一个合格实体会提前停下。蓄满不会自动冲，失去资格或取消输入不会替你释放。
- **原版挖掘与交互兼容：** 天使战斗键仅在**空手**且未瞄准方块挖掘/地面方块交互时生效；手持工具/物品可正常挖掘、放置、吃喝、开容器、与实体互动或使用武器普攻。背包界面和其他角色仍按各自规则操作。
- **高速撞击（含碰撞前后 ±0.5 秒单体免疫）、缓落与 1 秒待飞：** 飞行速度达到 `>= 0.72` 格/刻（`14.4` 格/秒）时撞击敌对生物会按速度结算 `3.0..14.0` 点撞击伤害与击飞（单目标 14 刻冷却，排除被抓携目标）；高速飞向目标或空中冲刺预测将在 `0.5` 秒（`10` 刻）内撞到该生物时，先暂存来自该生物的伤害——若在 `0.5` 秒内实际撞上则免除暂存伤害并额外获得撞击后 `0.5` 秒对该生物的无敌，若未撞上则在 `0.5` 秒后补结算给玩家（仅限该目标生物，不影响其他生物或环境伤害）；空中失速下落时被动缓落免摔伤；落地后获得 1 秒（20 刻）**待飞**窗口，期间外观为地面姿态但飞行控制保持衔接，**抬头**或按跳跃均可跳过起飞前摇直接沿视线拉起升空（按潜行可主动取消待飞留在地面）。
- **Palladium 能力栏 3 项基础技能（`data/xgeneration/palladium/powers/angel.json`）：**
  - **合翼防御（`wing_guard`）**：按住将双翼合拢护于身前（`wing_guard` 动画），正面 110° 扇区减伤 72% 并格挡/弹开正面投射物。
  - **振翅掀风（`wing_gust`）**：双翼前扇至第 10 刻发力帧时，将前方 7.0 格 / 85° 扇区内所有可移动实体（生物、玩家、掉落物、船、矿车、TNT、盔甲架、投射物等）强力吹开并熄灭火焰。
  - **抓人携飞（`aerial_carry`）**：将身前 3.5 格内非 Boss 生物抓至双手前携飞（客户端零延迟贴手同步、被抓生物失重且无法攻击天使、免疫撞击伤害）；松手缓落，高速飞行中松手可将其向前甩出。
- **World controls:** bare-handed Attack performs alternating left/right horizontal wing strikes; bare-handed ground Use performs a non-repeating two-wing heavy sweep; bare-handed airborne Use charges and releases a directional dash (`11.0..22.5` blocks). Holding items or mining/interacting with blocks retains vanilla behavior. Ordinary Angel gene and white-wing profile are required; metal Archangel and other heroes are unaffected.

## 实现 / Integration

- `dev.xgeneration.angel.AngelCombat` & `AngelCarry`: server-owned eligibility, ground/airborne gates, timings, high-speed ramming (`ramTick`), target selection, frontal guard mitigation & projectile deflection, tick-10 all-entity gust (`wingGust`), carry grab/release/throw & attack suppression, and cooldowns.
- `AngelCombatNetwork` / `angel.client.AngelCombatClient` / `AngelCarryClient` / `AngelHeldInput`: combat wire **v2** (`BUFFET`, `CHARGE_BEGIN`, `CHARGE_RELEASE`, `CHARGE_CANCEL`, `HEAVY_SLASH`, `GUARD_BEGIN`, `GUARD_END`, `GUST`, `CARRY_TOGGLE`), authoritative dash frames, and `CarryLink` client-side hand-snap sync.
- `AngelDashMotion` / `AngelDashClient` / `AngelDashMoveGuardMixin`: authoritative dash trajectory, first-contact stop, and movement guard.
- `FlightClientState` / `FlightHudOverlay`: feather-fall passive and 20-tick poised takeoff window (`待飞 · 按 空格 瞬时起飞`).
- `AngelCombatBodyPose` and `AngelWingCombatOverlay`: layer confirmed combat/guard/carry poses on player and authored wings (`angel_attacks.animation.json`: `wing_slash_left_{ground,air}`, `wing_slash_right_{ground,air}`, `wing_heavy`, `wing_guard`, `dive_ready`, `dive_impact`; `angel_charge.animation.json`: `charge_draw`, `charge_hold`, `charge_release`).
- `AngelCombatVfx` & `AngelCombatPhotonFx`: 3D helical wind ribbons rendered exclusively during `DASH_CHARGE` (Oculus-safe `entityTranslucentEmissive`, clear of first-person center crosshair); left-click and ground right-click VFX disabled per playtest feedback.

## 验收 / How to verify

1. With a real Angel, hold the mapped Attack key across multiple cooldowns (ground and air) and verify alternating left/right single-wing strikes without disturbing the off-wing, then release. Equip items in both hands and test block, item, entity and vanilla-melee suppression. Repeat as a non-Angel and as Archangel; menus still work normally.
2. On the ground, press Use to verify the two-wing heavy sweep (`HEAVY_SLASH`), body pose, 36-tick cooldown, hold no-repeat, menu cancel, and airborne rejection (never fires in flight).
3. In hover or flight, release after 0, 12, 24 and more than 24 ticks; compare distance, forward/up/down aim at release, first contact with either a wall or an eligible entity, cancellation and no spontaneous activation in free fall. Each confirmed release can deal at most one hit.
4. Check ordinary flight and camera against the user-accepted trace oracle. Separate Forge/server, client-side input/sampler and real in-world Oculus/Photon observations; an offline build or unit assertion alone does not prove a visible in-game effect.
