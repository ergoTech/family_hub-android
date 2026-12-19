# Еталон: що змінилося з v1.11.0 до v1.16.0

Звірено 2026-12-19, задача [#95](https://github.com/ergoTech/family_hub-android/issues/95).

| Репозиторій | Було | Стало |
|---|---|---|
| `fh:` devXpro/family-hub | v1.11.0 (`bc9d1e6`), iPhone-додаток 0.7.0 | v1.16.0 (`dccaee4`), iPhone-додаток 1.0.1 |
| `gk:` devXpro/mcp-gatekeeper | v0.9.0 (`7bf8229`) | v0.10.1 (`020cb7a`), версія з `fh:go.mod:11` |

`main` family-hub (`e30efe9`) відрізняється від тега v1.16.0 лише текстами для App Store; контракти ті самі.

## Висновок

- **Нинішній Android-додаток на хабі v1.16.0 має працювати далі:** зміни контракту додають нові поля й маршрути, старих не
  прибрано. Висновок із порівняння контрактів і коду; на справжньому хабі v1.16.0 не перевірено.
- **Одна розбіжність у вже змердженому форматі:** хеш запиту на підтвердження з новим полем `trust` (T8.1). Поки ключів
  пристрою в Android немає, людина її не побачить; до T8.4 її треба виправити.
- **Перейти на рядки v1.16.0 просто зміною тега не можна:** генератор зупиняється з помилкою.
- **Блокери B1, B2 і B3 лишилися.** Стан — у кінці документа.

## Контракти сервера

| Що змінилося | Де | Змерджені картки | Відкриті картки | Висновок для Android |
|---|---|---|---|---|
| Discovery: `tab_pages`, `form_fields` | `fh:internal/wellknown/wellknown.go:57-90` | T1.2, T2.2 | T3.5, T3.6 | Не читаємо й не зберігаємо у знімок. ERG-T0QYG |
| `GET /api/account`: `people_colors`; палітра з 8 кольорів | `fh:internal/admin/account.go`, `fh:pkg/contract/people.go`, `fh:docs/snippets/people-palette.json` | T1.3, T2.4, T2.5 | T3.5 | Кольори людей не збігаються з вебсайтом та iPhone. ERG-Z36HT |
| `GET /api/account`: `self_delete`; `DELETE /api/me`; коди `last_owner`, `superadmin`; дія журналу `account.member.leave` | `gk:docs/NATIVE.md` («Deleting your own account»), `fh:docs/SECURITY.md` | T1.3, T2.4, T2.7 | T4.5, T6.3 | Людина не може сама видалити акаунт. ERG-47GNH |
| Вкладки: у рядка `people`, `page`, `lead`, `tap`; `preview` секції; `icon` дії; маршрут `GET …/modules/{id}/tab/page`, код `gone` | `fh:docs/CONTRACT.md` («Tabs»), `fh:pkg/contract/tab.go` | — | T3.5 (у роботі) | Старі клієнти ці ключі пропускають. Агенту T3.5 написано; окремої картки на нові елементи немає, див. «Відкриті питання» |
| Нові іконки вкладок, зокрема статусні | `fh:docs/snippets/tab-icons.json` | — | T3.5 (у роботі) | Невідома назва не повинна ламати екран. Агенту T3.5 написано |
| Відповідь дії чи форми: `confirm` і правила R1–R9 | `fh:docs/CONTRACT.md` («A confirmation in place») | — | T3.5, T3.6, T8.4 | До T8.4 поле ігноруємо, показуємо `toast` |
| Форми: типи `textarea`, `emoji`, `choice`, `people`; `options`, `scan`, `pins`, `help` | `fh:docs/CONTRACT.md` («Forms»), `fh:pkg/contract/form.go` | — | T3.6 | Бриф T3.6 доповнено |
| **Обов'язково для клієнта:** форму чи налаштування з неунікальними або недійсними ключами полів не малювати й не надсилати | `fh:docs/CONTRACT.md` («Forms») | — | T3.4 (у роботі), T3.6 | Правило безпеки. Агенту T3.4 написано, бриф T3.6 доповнено |
| `help` у полі налаштувань | `fh:docs/CONTRACT.md`, `fh:pkg/contract/contract.go` | T3.1 | T3.4 (у роботі) | Підказку не показуємо. ERG-H04ZM |
| Запечатане автозаповнення форм (`bundle`, правила A1–A5, C1–C5) | `fh:docs/CONTRACT.md`, `fh:docs/PUSH.md`, `fh:pkg/contract/confirm/prefill.go`, `fh:docs/snippets/prefill-vector.json` | — | T8.2, T8.3, T8.5 | Брифи доповнено |
| Підтвердження: `trust` (пара з отримувачем) у запиті й у `RequestTuple` | `fh:docs/PUSH.md`, `fh:pkg/contract/notify.go`, `fh:pkg/contract/confirm/request.go` | T8.1 | T5.2, T8.4 | Наш хеш для такого запиту хибний. ERG-4KR1P |
| Реєстрація пристрою: `confirm_features` | `fh:docs/PUSH.md`, `fh:internal/notify/devices.go` | — | T7.3, T8.3, T8.4 | Хаб шле `trust` лише пристроям, які це оголосили. Оголошуємо після T8.4 |
| Екран дзвінка: `title` — хто дзвонить, назва модуля — handle | `fh:docs/PUSH.md` | — | T7.5 | Уточнення, бриф доповнено |
| `FH_APP_SCHEME` за замовчуванням `familyhub`, `off` вимикає; нова `FH_APP_CONNECT=off` | `fh:internal/config/config.go:78-84`, `fh:docs/INSTALL.md:597,677` | — | T9.1, T9.2 | Тестовий хаб налаштовується простіше |
| Імена мусять мати видимий символ (400 `invalid`) | `gk:docs/NATIVE.md`, `gk:auth/names.go` | — | T4.2 | Нового коду не треба |

**Не змінилися:** формат і запечатування пушу (T7.1), публічні маршрути сповіщень і дзвінків (T7.2), `pkg/contract/sealed`
(T3.3), автентифікатор додатка (T1.4), обмін App connect (`gk:auth/appconnect.go`, `gk:auth/appattest.go`), канонічні вектори.

## iPhone-додаток

| Що змінилося | Де | Змерджені картки | Відкриті картки | Висновок для Android |
|---|---|---|---|---|
| Каталоги рядків: 90 нових ключів, видалено `connect.copied`, нова таблиця `DemoContent` (285 ключів-текстів) | `fh:ios/FamilyHub/Resources/*.xcstrings` | T0.2, T0.4, T6.1 | T3.7 (у роботі) | Генератор падає, 27 із 84 Android-замін застаріли. ERG-G05V3 |
| Вкладка «Сім'я»: «Видалити мій акаунт» | `fh:ios/FamilyHub/UI/Family/LeaveView.swift` | T2.4 | — | ERG-47GNH |
| Вкладка «Сім'я»: «Про застосунок» (політика приватності, підтримка, версія) | `fh:ios/FamilyHub/UI/Family/AboutLinks.swift` | T2.4 | T6.3, T7.6 | Потрібне рішення, чиї адреси. Чернетка ERG-92W10 |
| Демо-режим з екрана привітання O1 | `fh:ios/FamilyHub/Model/Demo.swift`, `fh:ios/FamilyHub/UI/Demo/` | T1.7 | T6.3 | Потрібне рішення. Чернетка ERG-XV8WZ |
| Лапки навколо назв: `ar`, `tr`, `pt`/`pt-BR`, `zh-Hant` | `fh:ios/FamilyHub/UI/Admin/AdminLogic.swift` | T4.1 | T4.2, T4.4 | ERG-2P64N |
| Сторінка модуля: посилання відкриває зовнішній браузер | `fh:ios/FamilyHub/UI/Admin/AdminModulePage.swift` | — | T4.4 | Бриф доповнено |
| ChatGPT: аркуш із кроками й адресою замість посилання; натискання адресу більше не копіює | `fh:ios/FamilyHub/UI/Services/ChatGPTSheet.swift`, `AssistantConnect.swift` | — | T3.7 (у роботі) | Агенту T3.7 написано |
| Налаштування: «Відкинути зміни?», кнопка активна лише для повної форми | `fh:ios/FamilyHub/UI/Services/SetupSheet.swift`, `SetupForm.swift` | — | T3.4 (у роботі) | Агенту T3.4 написано |
| Форми: новий вигляд, сканер QR | `fh:ios/FamilyHub/UI/ModuleTabs/ModuleFormSheet.swift`, `ScanFormView.swift` | — | T3.6 | Бриф доповнено |
| Вкладки модулів: сторінки рядків і секцій, люди, значки | `fh:ios/FamilyHub/UI/ModuleTabs/` | — | T3.5 (у роботі) | Див. «Відкриті питання» |
| Підтвердження: аркуш пари, відкриття з відповіді, перечитування екранів після закриття | `fh:ios/FamilyHub/Confirm/` | — | T5.2, T8.4 | Брифи доповнено. Банер і список (T5.1) працюють без змін |

## Заведені картки

Усі в Paseo Dash, проєкт `family_hub-android`; жодну не запущено.

| Картка | Що робить | Розбіжність у змерджених |
|---|---|---|
| ERG-G05V3 | Репозиторій на v1.16.0: генератор, заміни, рядки, CI `reference`, `SOURCES.md`, `AGENTS.md` | T0.2, T0.4, T6.1 |
| ERG-T0QYG | Discovery: `tab_pages`, `form_fields` | T1.2, T2.2 |
| ERG-47GNH | «Видалити мій акаунт» | T1.3, T2.4, T2.7 |
| ERG-Z36HT | Кольори людей за `people_colors` | T1.3, T2.4, T2.5 |
| ERG-H04ZM | `help` у полях налаштувань | T3.1 |
| ERG-2P64N | Лапки за мовою | T4.1 |
| ERG-4KR1P | `trust` у запиті й `RequestTuple` | T8.1 |
| ERG-92W10 (чернетка) | «Про застосунок» | T2.4 |
| ERG-XV8WZ (чернетка) | Демо-режим | T1.7 |

Одна картка закриває кілька T-карток там, де зміна спільна і розділити її не можна. Наприклад, генератор, заміни й тег у CI
мусять змінитися одним PR, інакше job `reference` червоний.

**Не зачеплено:** T0.1, T0.3, T0.5, T0.6, T1.1, T1.4–T1.6, T1.8, T1.9, T2.1, T2.3, T2.6, T3.2, T3.3, T5.1, T5.3, T7.1, T7.2.
Окремі їхні рядки оновить ERG-G05V3; FakeHub (T0.6) доповнюється разом із кожною функцією.

## Блокери станом на 2026-12-19

| Блокер | У v1.16.0 | Серверна робота |
|---|---|---|
| B1, пуші | `platform must be ios or watchos`, `fh:internal/notify/devices.go:249-250` | [family-hub #15](https://github.com/devXpro/family-hub/pull/15) відкрито, конфліктує; картка ERG-0Z0E6 |
| B2, ключі пристрою | лише `ios`: `fh:internal/notify/confirms.go:263`, `:328`, `:808-814` | [family-hub #14](https://github.com/devXpro/family-hub/pull/14) відкрито, конфліктує; картка ERG-R557C |
| B3, App connect | лише Apple App Attest, `gk:auth/appconnect.go:166-176` | [mcp-gatekeeper #1](https://github.com/devXpro/mcp-gatekeeper/pull/1) змерджено в `main` 2026-12-12, але у v0.10.0 і v0.10.1 його немає. Потрібні реліз і зміна в хабі |

## Відкриті питання

1. **Нові елементи вкладок** (сторінки рядків і секцій, люди, значки, `tap`, `preview`) не входять у T3.5 і не мають картки.
   Завести її варто після мержу T3.5.
2. **«Про застосунок»:** чиї політика приватності й адреса підтримки (ERG-92W10).
3. **Демо-режим:** чи потрібен він в Android (ERG-XV8WZ).
4. **ChatGPT у T3.7:** лишити поведінку v1.11.0 чи взяти новий аркуш.

## Як перевірено

- Порівняння тегів: `git diff v1.11.0 v1.16.0` (family-hub) і `v0.9.0 v0.10.1` (mcp-gatekeeper).
- SHA-256 `confirm-vector.json`, `push-vector.json` і `app-authenticator.json` у нових тегах збігаються з `vectors/SOURCES.md`.
- `go test ./pkg/contract/sealed ./pkg/contract/confirm -run TestSwiftVector` на v1.16.0 з нашими `kotlin-vector.json`:
  зелено.
- `tools/xcstrings2android.py` на v1.16.0, на тимчасовій копії: помилка `$1,284.50: not a resource name`; без таблиці
  `DemoContent` зупиняється на застарілій заміні `confirm_done_forged_title`.

**Не перевірено:** зворотні перевірки наших push-вектора й вектора автентифікатора на нових тегах (їх ганяє CI після
ERG-G05V3; код запечатування й автентифікатора між тегами не змінився); робота застосунку на справжньому хабі v1.16.0.
