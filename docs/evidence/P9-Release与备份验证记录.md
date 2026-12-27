# P9 Release 链路与备份 E2E · 验证记录（2026-12-26）

> 对应总方案 V2.0 §18「P9：稳定化、发布和交付」的**首批增量**（代码完成 + 自动化验证通过，随最终统一提交交付；最终统一提交不写新 commit SHA / CI Run，尚未产生）。
> **状态口径**：本批标"代码完成 + 自动化验证通过，随最终统一提交交付"；P9 **仍 PARTIAL**——无真实发布签名、无真机验收、三 AVD 未全跑、未 AAB/上架（见 §6）。
> 前序：上一提交 `cbbe3b6`（CI Run `51953561742` success）；P1-A 已提交 `3b8f5c6b71cb21d504e55d91d5751139dadc3c96`（CI Run `51916467495` success）；P1-B 与 P2–P7 各首批（含 P2 更新日历与自然时间解析、P3 信息箱真实化、P4 记忆检索空间与评测、P5 经验学习与复用首批，数据库 schema v8）已随统一提交交付的历史记录保留。
> 验证级别：JVM 通过 ✅（899/899，最终统一提交全量，含 P2/P3/P4/P5/P6；P6 批次快照为 843、P3 批次快照为 854、P5 批次快照为 870、P2 批次快照为 884）/ 模拟器 instrumented ✅（core:data 57/57、app UI 14/14，`zhuli_api36` API36/16KB）/ 发布 🧪 未做（无真实签名/AAB/上架）。

## 0. 结论摘要

- Release 构建链路（R8 + 资源收缩 + keystore.properties 可选签名）、CI Release 门禁（assembleRelease/lintVitalRelease/16KB/产物上传）与备份导出恢复 E2E 首批代码全部落地并通过自动化验证。
- **未做**：真实发布签名与上架、目标真机验收、三 AVD 全矩阵、AAB——P9 保持 PARTIAL，不写成 DONE。

## 1. 改动清单

| 文件 | 变更 |
|---|---|
| `app/build.gradle.kts` | 根目录 `keystore.properties` 存在时校验四项并创建 release signingConfig（缺文件只产出 unsigned APK）；release `isMinifyEnabled=true`、`isShrinkResources=true` |
| `app/proguard-rules.pro` | SQLCipher/AndroidX SQLite、Room、WorkManager Worker、kotlinx serialization、OkHttp 可选平台类、行号保留规则 |
| `keystore.properties.example` | 占位值模板（仓库根；`keystore.properties` 与 `*.keystore/*.jks` 已由 `.gitignore` 忽略，禁止提交密钥） |
| `.github/workflows/ci.yml` | 新增 `:app:assembleRelease :app:lintVitalRelease`、未签名 Release APK 的 16KB 静态门禁（check-16kb + zipalign -c -P 16），上传 `app-release-unsigned.apk` 与 `mapping.txt` |
| `app/src/androidTest/.../backup/BackupRoundTripInstrumentedTest.kt` | 真实加密数据库上的备份导出/恢复 E2E（见下） |

## 2. 备份导出/恢复 E2E（首批）

在**真实加密数据库**上依次验证：`exportSnapshot` → `previewImport` → 未确认 restore 被拒（`BACKUP_RESTORE_NOT_CONFIRMED`，库不变）→ 错口令被拒（`BACKUP_DECRYPT_FAILED`，库不变）→ confirmed restore 返回 `RequiresRestart` 且 `appearance.theme` 从 LIGHT 回到 DARK；测试后清理临时导出文件并还原设置。

## 3. 验证命令与结果

| 门禁 | 结果 |
|---|---|
| `:app:assembleRelease` | BUILD SUCCESSFUL（R8 后未签名 APK **12,200,407 字节**，SHA-256 `AFFBFD767DA66B548499E5A997283B8F81E4E2B62BC63165B222BB09116D7BCB`） |
| `:app:lintVitalRelease` | BUILD SUCCESSFUL |
| check-16kb / zipalign（未签名 Release APK） | PASS |
| mapping.txt | **51,181,550 字节**（`app/build/outputs/mapping/release/mapping.txt`，随发布保存） |
| 冒烟签名（一次性密钥库 + 临时 keystore.properties，均已被忽略、测试后删除） | signed `app-release.apk` **12,208,599 字节** SHA-256 `5BCD77B8A59B3E45C4BD70716B0FABFEB7D25D5FB5D354301EF28AFFAD95348C`，apksigner v2 验证通过；仅为冒烟，**不是发布密钥**；安装 wipe 后 `zhuli_api36` 启动 MainActivity（冷启动 1347ms）、五页签点击后回到对话，进程存活、logcat 无致命异常；删除临时密钥后重建未签名 Release 指纹复现 5B4A…7A44 |
| App instrumented（`zhuli_api36`） | **14 / 14 通过**（MainNavigationTest 1 + NaturalTimeReminderInstrumentedTest 1 + BackupRoundTripInstrumentedTest 1 + InboxProjectionInstrumentedTest 1 + InboxUiInstrumentedTest 1 + ExperienceFlowInstrumentedTest 1 + ProactiveScanInstrumentedTest 1） |
| 全模块 JVM（最终统一提交全量，含 P2/P3/P4/P5/P6） | **899 / 899 通过** |
| Debug APK（最终统一提交构建，schema v8） | **49,697,616 字节**，SHA-256 `8C3319773F66935033479600251C843048418C513C50BEBF4612B4667F67F75F` |

## 4. 边界与未覆盖（P9 保持 PARTIAL，不得写成 DONE）

- **无真实发布 keystore/签名凭据**：当前产物为 unsigned；真实市场发布需用户提供密钥与发布凭据。
- **未生成 AAB、未上架**。
- **未在目标真机 Nubia NX733J 验收**（仅模拟器）。
- **仅 `zhuli_api36` 一个 AVD 通过**，三 AVD 全矩阵（API36/API37/API36-16KB）未跑。
- CI 新增步骤仅本地验证通过，远端结果以最终提交后运行记录为准。
- P8（OAuth/Health/真实物流轨迹）仍外部阻塞。

## 5. 发布说明

详见 `docs/release/发布候选说明.md`（Release 配置、keystore.properties 用法、R8/mapping.txt、CI 门禁、备份 E2E、产物清单与阻塞）。
