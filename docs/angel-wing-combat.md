# 普通白翼天使：两种攻击 / White-wing Angel combat

仅为普通白翼天使添加战斗动作。大天使的金属翼、其他英雄和当前玩家的存档不属于本改动。普通飞行模型与原有 15 段动作保持原样；新动作是独立的短时叠加，不是重做飞行。

## 操作与边界 / Controls

- **按住攻击键（默认左键）反复翼击。** 每次间隔至少 12 刻（0.6 秒），第 4 刻扇出；近敌受到轻伤、击退和短暂减速。松开不再起下一击，已经起手的动作会收完。
- **飞行中，按住使用键（默认右键）蓄力；松开才朝当时的准星冲撞。** 不再要求自然俯冲，也不会追踪目标。轻点约 4.5 格，蓄 12 刻约 13.5 格，24 刻（1.2 秒）蓄满约 22.5 格；这些是无阻挡的上限。碰上方块或第一个合格实体会提前停下。蓄满不会自动冲，落地、失去资格或取消输入不会替你释放。
- 普通白翼天使在世界内占用两个按键，无需空手。不要期待同一点击还能挖方块、放东西、吃喝、开容器、与实体互动或用持有的剑普攻；背包界面和其他角色仍按各自规则操作。
- **World controls:** hold Attack for repeated wing strikes. During winged flight hold Use, then release to dash along the release-time look direction. Charging increases range, not homing. Both controls use the player's actual bindings, not fixed mouse buttons. The ordinary Angel gene and white-wing profile are required; debug appearance alone and metal Archangel do not grant combat.

## 实现 / Integration

- `dev.xgeneration.angel.AngelCombat`: server-owned eligibility, timings, target selection, effects and cooldowns. Client requests express intent, not target, resulting damage, flight state, hit position or grant of power.
- `AngelCombatNetwork` / `angel.client.AngelCombatClient`: combat wire **v2**; IDs 0/1 are intent and observer motion, 2/3 are authoritative dash frame and owner acknowledgement. Both ends need the same combat version. The independent aero-flight v2 wire is unchanged.
- `AngelDashMotion` owns aim, distance, contact and actual displacement only during confirmed combat; `AngelDashClient` follows those frames. `AngelDashMoveGuardMixin` guards position reports while that move is authoritative. The ordinary flight solver is not retuned.
- `AngelCombatBodyPose` and `AngelWingCombatOverlay` layer confirmed state on the player and authored wings. Original rig/atlas and 15 flight + 4 previous combat clips are preserved. Separate `assets/xgeneration/animations/angel/angel_charge.animation.json` adds `charge_draw`, `charge_hold`, and `charge_release`.
- `AngelCombatPhotonFx` reads four compressed Photon emitters from `assets/xgeneration/fx/angel/` (buffet, charge, wake, impact). It uses the existing Photon dependency and an original wind texture. Starts are driven by confirmed actions; VFX do not grant hits or movement.

## 验收 / How to verify

1. With a real Angel, hold the mapped Attack key across multiple cooldowns, then release. Equip items in both hands and test block, item, entity and vanilla-melee suppression. Repeat as a non-Angel and as Archangel; menus still work normally.
2. In hover or flight, release after 0, 12, 24 and more than 24 ticks; compare distance, forward/up/down aim at release, first contact with either a wall or an eligible entity, cancellation and no spontaneous activation in free fall. Each confirmed release can deal at most one hit.
3. Check ordinary flight and camera against the user-accepted trace oracle. Separate Forge/server, client-side input/sampler and real in-world Oculus/Photon observations; a build or a class reference alone does not prove a visible effect.
