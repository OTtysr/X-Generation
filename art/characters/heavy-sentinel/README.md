# 重型哨兵 · 开发版

本模型根据用户提供的参考图制作。打开 [HeavySentinel.bbmodel](HeavySentinel.bbmodel) 可查看 191 个立方体、47 个骨骼组与六套动作。工程内嵌亮灯预览贴图。游戏使用单独的 256×256 底色和发光遮罩，能在休眠、唤醒和倒地时改变亮度。

[头部近景](head.png) · [四视图](preview.png) · [关键帧](motions.png) · [动作预览](animation.gif)

## 开发测试

在临时测试世界的平坦空地使用重型哨兵刷怪蛋或以下指令。预留至少 4 格宽、6 格高的空间。

~~~mcfunction
/summon xgeneration:heavy_sentinel ~ ~ ~10
/summon xgeneration:heavy_sentinel ~ ~ ~10 {Dormant:1b,GuardRadius:16}
~~~

第一条生成会启动的守卫，第二条生成休眠版。两条任选一条。生存或冒险玩家进入视线后会成为目标。默认警戒中心是生成点，范围 24 格，首次索敌距离 18 格。没有自然生成、地形破坏或工厂世界生成。后续工厂可以在服务端调用 guard(center, radius, true) 设置休眠岗哨，再调用 alert() 唤醒。

在仓库根目录运行以下命令启动独立单人测试。它在 build/sentinel-qa 创建随机命名的平坦测试世界，自动关闭测试客户端。检查输出中的 SentinelQA 标记，Gradle 成功不代表每条断言通过。

~~~powershell
.\gradlew.bat runClient -PsentinelQA
~~~

## 美术维护

编辑前备份手工修改的工程。生成器以 Python 几何、调色板、关节和关键帧为源，重跑会覆盖同名输出。Blockbench 中的手动调整需同步到生成器。使用 Python 3、Pillow、Node 和 Blockbench Models Toolkit 的 dist 目录。

~~~powershell
python tools/heavy_sentinel.py
node tools/heavy_sentinel.mjs --frames
~~~

可通过环境变量 SENTINEL_TOOLKIT 指定本机 dist 路径。第一个命令写入 Forge 骨骼、动作、底色和发光贴图，第二个导出 Blockbench 工程、两张预览图和 build/sentinel-frames 的序列帧。GIF 为 20 帧每秒的离线预览。游戏中注视角度、受击优先级和行走速度由实体实时控制。
