# ExpandedEnderChest

[![Minecraft](https://img.shields.io/badge/Minecraft-Paper%2026.1.2-00AA00?style=flat-square&logo=minecraft)](https://papermc.io/)
[![Java](https://img.shields.io/badge/Java-25-ED8B00?style=flat-square&logo=openjdk)](https://adoptium.net/)
[![Build](https://img.shields.io/badge/Build-Maven-C71A36?style=flat-square&logo=apachemaven)](https://maven.apache.org/)
[![API](https://img.shields.io/badge/Paper%20API-26.1.2.build.74--stable-3B82F6?style=flat-square)](https://repo.papermc.io/)
[![i18n](https://img.shields.io/badge/i18n-Auto%20Locale%20(zh__TW%20%7C%20zh__CN%20%7C%20en__US)-9333EA?style=flat-square)](#多語言自動偵測系統-auto-locale-detection)
[![License: MIT](https://img.shields.io/badge/License-MIT-F59E0B?style=flat-square)](LICENSE)

純淨原生手感的 Minecraft **Paper 26.1.2** 擴充終界箱插件，將原版 27 格終界箱擴充為 **54 格雙層大箱子**並維持原版標準堆疊上限（64 / 16 / 1），內建 **自動偵測玩家客戶端多語言（Auto i18n）**、**分級管理員權限（`READONLY` / `EDIT`）**、**原子化無損原版資料轉移**與 **54 格前後快照管理員審計系統**。

---

## 核心特色

- **純淨 54 格擴充終界箱 + 100% 原版操作手感**
  - 右鍵點擊終界箱方塊（`ENDER_CHEST`）即可開啟 54 格雙層大箱子並播放原版開關音效；潛行並手持方塊右鍵時保留原版放置方塊行為。
  - 直接採用原生 `Inventory` 與原版 `ItemStack` 儲存，自然遵守原版堆疊規則（一般物品 64、雪球／終界珍珠 16、界伏盒／工具／武器／盔甲／附魔書 1），無 Lore 污染、無虛擬數量修改。
  - 對箱子擁有者與 `EDIT` 管理員**不攔截任何原生點擊與拖曳事件**，完整支援原版雙擊聚集、拖曳平分、數字鍵 `1–9` 交換、`F` 鍵副手交換與 Shift 快速移動。
- **嚴格唯讀保護與即時撤權**
  - 擁有者與管理員共用同一份原生 54 格 `Inventory`，確保多人同時檢視即時同步、杜絕 Split-Brain 刷物品。
  - 唯讀管理員（`READONLY`）透過 `/ec see <玩家>` 查看他人終界箱時，攔截其所有點擊與拖曳操作並提示權限不足，完全不影響箱子擁有者本人操作。
  - 執行 `/ec revoke <管理員>` 時立即撤銷權限並強制關閉該管理員正開啟的他人終界箱介面。
- **自動偵測玩家客戶端語言（Auto Locale Detection / i18n）**
  - 透過 Paper 原生 `player.locale()` 自動偵測玩家遊戲語系，即時切換介面標題、提示訊息與 `/ec help` 說明選單。
  - 內建 `zh_TW`（適用 `zh_TW` / `zh_HK` / `zh_MO`）、`zh_CN`（適用 `zh_CN` / `zh_SG`）、`en_US`（適用 `en_*` 及未收錄語系的預設回退），並自動釋出至 `plugins/ExpandedEnderChest/lang/` 供服主自由修改或新增自訂語言檔。
  - 監聽 `PlayerLocaleChangeEvent`：玩家於遊戲設定內切換語言時，若正開啟終界箱會自動無縫刷新視窗標題語系。
- **原子化原版 27 格無損轉移與防損毀存檔**
  - 玩家首次開啟時：快照原版 27 格終界箱 → 立即清空 `player.getEnderChest()` → 立即建立並寫入 `playerdata/<UUID>.yml` → 載入物品並存檔，防止並發重複匯入。
  - 直接序列化儲存 54 格 `ItemStack[]` 陣列，採用 `.tmp` 臨時檔寫入 + 原子移動（`ATOMIC_MOVE`），並在關閉介面、玩家斷線、死亡、跨世界傳送、踢出與伺服器關閉時自動存檔。
- **零延遲離線玩家查詢（防主執行緒卡頓）**
  - 優先使用在線匹配與 Paper 專屬 `Bukkit.getOfflinePlayerIfCached(name)` 快取查詢，絕不於主執行緒發送同步 Mojang API 網路請求。
- **管理員 54 格前後快照審計紀錄**
  - 具備編輯權限的管理員修改他人終界箱時，比對開啟前（`before`）與關閉後（`after`）54 格 `ItemStack[]` 差異，以標準英文格式記錄（如 `Slot #0: DIAMOND x64 -> x32 (-32)`），方便後台統一檢閱。
  - 智慧過濾：未實際互動或前後快照無差異時不產生空紀錄檔。

---

## 多語言自動偵測系統（Auto Locale Detection）

| 語言檔 | 對應客戶端語系 | 備註 |
| :--- | :--- | :--- |
| `lang/zh_TW.yml` | `zh_TW`、`zh_HK`、`zh_MO`（繁體中文） | 支援 MiniMessage 色彩格式 |
| `lang/zh_CN.yml` | `zh_CN`、`zh_SG`（简体中文） | 支援 MiniMessage 色彩格式 |
| `lang/en_US.yml` | `en_*` 及所有未收錄語系 | 預設回退語言（Fallback） |
| `lang/<自訂>.yml` | 例如 `ja_JP.yml`、`ko_KR.yml` | 放入 `lang/` 目錄即自動載入，缺漏鍵自動回退 `en_US` |

- 控制台（Console）執行指令時，統一使用 `config.yml` 的 `default-locale`（預設 `"zh_TW"`）。
- 若服主將 `auto-detect-locale` 設為 `false`，則全服玩家與控制台統一使用 `default-locale`。

---

## 指令與權限

使用 Paper `LifecycleEvents.COMMANDS`（Brigadier API）註冊統一 `/ec` 指令（別名 `/expandedenderchest`）：

| 指令 | 說明 | 權限需求 | Tab 補全 |
| :--- | :--- | :--- | :--- |
| `/ec` 或 `/ec help` | 依執行者權限與語系動態顯示可用指令選單 | 所有人 | — |
| `/ec see <玩家名稱>` | 查看／編輯指定玩家的 54 格擴充終界箱 | OP、`expandedenderchest.admin` 或 `config.yml` 授權名單 | 在線／已授權玩家名稱 |
| `/ec grant <玩家名稱> [readonly/edit]` | 授權指定管理員為 `READONLY` 或 `EDIT` 並立即儲存 | 僅限 OP 或控制台 | 玩家名稱、`readonly`、`edit` |
| `/ec revoke <玩家名稱>` | 從 `config.yml` 移除指定管理員權限並立即強制關閉其檢視介面 | 僅限 OP 或控制台 | 已授權管理員名單 |
| `/ec list` | 列出所有已授權管理員名稱、UUID 與權限等級 | 僅限 OP 或控制台 | — |
| `/ec history <玩家名稱>` | 由新到舊顯示該玩家最近 5 筆管理員修改時間戳記、操作者與異動摘要 | 僅限 OP 或控制台 | 玩家名稱 |

### 權限節點

| 節點 | 說明 | 預設 |
| :--- | :--- | :--- |
| `expandedenderchest.admin` | 允許透過 `/ec see <玩家名稱>` 查看並以 `EDIT` 權限編輯任意玩家的 54 格擴充終界箱 | `op` |

---

## `config.yml` 與資料夾結構

### `plugins/ExpandedEnderChest/config.yml`

```yaml
# 控制台、預設回退或關閉自動偵測時使用的語系
default-locale: "zh_TW"

# 是否透過 Paper player.locale() 自動偵測玩家客戶端語系
auto-detect-locale: true

# 已授權管理員清單（由 /ec grant 與 /ec revoke 自動管理）
admins:
  00000000-0000-0000-0000-000000000001:
    name: ModeratorAlex
    level: READONLY
  00000000-0000-0000-0000-000000000002:
    name: SeniorAdminSteve
    level: EDIT
```

### 伺服器資料夾結構

```text
plugins/ExpandedEnderChest/
├── config.yml                                           # 語系開關與管理員授權名單（READONLY / EDIT）
├── lang/                                                # 自動釋出的可自訂多語言檔（MiniMessage 格式）
│   ├── zh_TW.yml                                        # 繁體中文（zh_TW / zh_HK / zh_MO）
│   ├── zh_CN.yml                                        # 简体中文（zh_CN / zh_SG）
│   └── en_US.yml                                        # English（en_* 與預設回退語言）
├── playerdata/
│   └── <玩家UUID>.yml                                   # 原生 54 格 ItemStack[] 陣列存檔
└── history/
    └── <目標玩家UUID>/
        └── <yyyy-MM-dd_HH-mm-ss>_by_<管理員名稱>.yml    # 前後 54 格快照差異摘要與完整快照（本地時區）
```

### 專案原始碼結構

```text
ExpandedEnderChest/
├── pom.xml
├── README.md
└── src/main/
    ├── java/com/expandedenderchest/
    │   ├── ExpandedEnderChestPlugin.java                # 插件主類別與生命週期管理
    │   ├── audit/
    │   │   ├── AuditHistoryManager.java                 # 歷史紀錄讀寫、路徑防護與智慧過濾
    │   │   └── AuditSession.java                        # 管理員開啟前後 54 格快照與標準英文差異比對
    │   ├── command/
    │   │   └── EcCommand.java                           # Paper Brigadier /ec 分級多語系指令系統
    │   ├── gui/
    │   │   └── ExpandedEnderChestHolder.java            # 原生 54 格共用 InventoryHolder
    │   ├── i18n/
    │   │   └── MessageManager.java                      # Paper Locale 自動偵測與 MiniMessage 語系管理
    │   ├── listener/
    │   │   └── EnderChestListener.java                  # 互動、唯讀防護、語系即時切換與自動存檔
    │   ├── model/
    │   │   └── EnderChestData.java                      # 54 格 ItemStack[] 序列化與快照工具
    │   ├── permission/
    │   │   ├── AccessLevel.java                         # READONLY / EDIT 列舉
    │   │   └── AdminPermissionManager.java              # config.yml 權限讀寫與動態判定
    │   └── storage/
    │       └── EnderChestManager.java                   # 原子化原版轉移與 .tmp 安全存檔管理
    └── resources/
        ├── config.yml
        ├── paper-plugin.yml
        └── lang/
            ├── zh_TW.yml
            ├── zh_CN.yml
            └── en_US.yml
```

---

## 安裝與編譯

### 環境需求

- **伺服器核心**：Paper 26.1.2（或相容 `api-version: '26.1'` 的分支）
- **執行環境 / 編譯環境**：JDK 25+
- **建置工具**：Apache Maven 3.9+

### 從原始碼編譯

```bash
mvn clean package
```

編譯完成後，可部署的 `.jar` 檔案將產生於：

```text
target/ExpandedEnderChest-1.0.0.jar
```

### 安裝步驟

1. 將 `target/ExpandedEnderChest-1.0.0.jar` 放入伺服器的 `plugins/` 資料夾。
2. 啟動或重啟 Paper 26.1.2 伺服器（不建議使用 `/reload`）。
3. 啟動後將自動於 `plugins/ExpandedEnderChest/lang/` 產生 `zh_TW.yml`、`zh_CN.yml`、`en_US.yml`，服主可自由調整文字內容。
4. 玩家右鍵終界箱時將自動無損轉移原版 27 格終界箱物品至 54 格擴充終界箱，並享完整原版操作手感。

---

## 授權條款（License）

本專案採用 [MIT License](LICENSE) 開源授權，詳情請參閱根目錄的 `LICENSE` 檔案。
