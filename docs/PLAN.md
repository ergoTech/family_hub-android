# Family Hub для Android: аналіз і план

Статус: затверджено користувачем 12.12.2026.

Станом на 2026-12-12; еталон звірено 2026-12-27. Що зроблено й що лишилося — на початку [TASKS.md](TASKS.md).

**Еталон**
- `fh:` — devXpro/family-hub **v1.22.0** (`56c8df2`), iPhone-додаток 1.4.0; з ним звіряються код, рядки й CI.
- `gk:` — devXpro/mcp-gatekeeper **v0.12.1** (`ea77424`), версія з `fh:go.mod`.
- План писали за v1.11.0 (`bc9d1e6`) і v0.9.0 (`7bf8229`), розділи 2–6 звірено за v1.16.0 (`dccaee4`) і v0.10.1
  (`020cb7a`). Що змінилося відтоді й кого це зачіпає: [android/etalon-v1.16.0.md](android/etalon-v1.16.0.md),
  [android/etalon-v1.17.1.md](android/etalon-v1.17.1.md), [android/etalon-v1.22.0.md](android/etalon-v1.22.0.md).
- Задачі цього репозиторію ці репозиторії не змінюють. Зміни сервера для Android (блокери B1–B3) — окремі задачі в
  окремих клонах, див. розділ 4.
- Шлях без префікса в розділах 2–6 теж означає `fh:` v1.16.0.

**Код Android** живе в окремому приватному репозиторії **ergoTech/family_hub-android** (trunk `main`). Форку
family-hub у цьому репозиторії немає.

**Позначки в таблицях**
- «1:1» — переносимо як є.
- «адапт.» — потрібна адаптація під Android.
- «блокер» — неможливо без змін сервера (family-hub чи mcp-gatekeeper).
- «не перевірено» — я не звіряв це з кодом чи документацією.

---

## 1. Головне

### Висновок

Android-додаток, майже такий самий, як iPhone-додаток, **можна зробити з нинішнім хабом v1.16.0 без жодних змін
сервера**. Це стосується всього, крім трьох речей:

1. Пушів: сповіщень, дзвінків, пуш-підтверджень.
2. Ключів пристрою: підтверджень `requires: device` і форм із полями `seal: device`.
3. App connect на хабах з App Attest (за замовчуванням він увімкнений).

**Що працює вже зараз:**
- Усі чотири вкладки: модулі, Сервіси, Сім'я, Адмін.
- Вхід власним автентифікатором додатка.
- Invite, device link і recovery link.
- Sealed-поля налаштувань.
- Підтвердження `requires: any` через опитування списку.
- Кілька хабів і офлайн-знімок.

Дані й формати платформонезалежні, тож Android може відтворити їх байт у байт. Для цього є тест-вектори: їх
перевіряє і Go-код сервера, і Swift-код.

Твердження брифу «ключ автентифікатора в Secure Enclave з Face ID» **неточне**:
- Ключ входу — це програмний P-256 у iCloud Keychain, і він синхронізується між пристроями
  (`ios/HubKit/Sources/HubKit/Auth/KeychainAppKeyStore.swift:14-20`).
- Face ID чи код-пароль запитує окремий `LAContext` перед кожним підписом
  (`ios/HubKit/Sources/HubKit/Auth/UserVerifier.swift:14-31`).
- У Secure Enclave з Face ID живуть інші ключі: ключі пристрою для підтверджень
  (`ios/HubKit/Sources/HubKit/Confirm/DeviceKeys.swift:208-220`).

### Блокери, від найважливішого

| # | Що заблоковано | Доказ | Найменша зміна сервера | Що робимо, поки виправлення немає |
|---|---|---|---|---|
| **B1** | Пуші: сповіщення модулів, дзвінки, пуш про підтвердження | `fh:internal/notify/devices.go:249-250` (лише `ios`/`watchos`), `:261-262` (лише `iPhone`/`Apple Watch`); `fh:internal/notify/config.go:74-75` (`FH_APP_BUNDLES`); `fh:internal/notify/http_test.go:215` (тест, що `android` відхиляється); relay працює лише через APNs (`fh:cmd/pushrelay/main.go:10-13`, `fh:internal/pushrelay/apns/apns.go:37-38`); маршруту, який можна опитувати замість пушів, немає (`fh:internal/notify/http.go:48-66`) | Платформа `android` з FCM-токеном; `FH_APP_BUNDLES=android:<id>`; FCM HTTP v1 у relay. Формат sealed-пейлоаду лишається; виклик має вміщатися в 4 КБ FCM | Етапи 0–6 без пушів; опитуємо список підтверджень, поки додаток відкритий; у налаштуваннях пишемо чесно, що пушів поки немає |
| **B2** | Ключі пристрою: підтвердження `requires: device`, конверти для отримувача, форми з `seal: device` | `fh:internal/notify/confirms.go:263`, `:328`, `:808-814` (ключі лише від `ios`); форми блокує `:328`: бандл перевіряється через `HoldsAgreeKey` (`fh:internal/tabs/forms.go:333`), а він бере agree-ключі лише з `ios`-пристроїв | Дозволити `keys` для `android`-пристрою в трьох місцях `confirms.go` (`:263`, `:328`, `:808-814`), бажано без вимоги пуш-токена | Схвалюємо лише `requires: any` (після step-up), відхиляємо будь-яке; для device-форм показуємо «заповніть на iPhone» |
| **B3** | App connect (вхід через сторінку хаба) на хабі з App Attest | Типове значення `fh:internal/gatekeeper/authconfig.go:30`; перевірка `gk:auth/appconnect.go:166-176` | Альтернатива для Android у `auth.AppAttest`: офлайн-перевірка Android Key Attestation. **Реліз є: v1.23.0** | На хабі без цього налаштування додаємо телефон через device link, invite чи recovery: вони працюють без атестації. На хабах з `FH_APP_ATTEST_APP_IDS=none` працює лише `/join` (B5) |
| **B5** | App connect через `/connect-app` у Chrome на Android: замість сторінки — «Start again in the app» (403). `/join` працює | `fh:internal/web/web.go`, `connectAppGate` (`main` на `8b0179f`): сторінку віддають лише на `Sec-Fetch-Site: none`, `same-origin` або без нього; Chrome на кожен перехід, який почав застосунок (Custom Tab, Auth Tab, звичайний `ACTION_VIEW`), шле `cross-site` (заміри — у розділі «B3. App connect») | **Рішення Романа** (`bac9d7e`), **реліз є: v1.23.0**. Хаб пропускає `cross-site` на `/connect-app`, коли `Referer` = `android-app://<applicationId>`, але лише якщо задано і `android:<applicationId>` у `FH_APP_BUNDLES`, і `FH_APP_ANDROID_CERT_DIGESTS`. Застосунок уже шле цей `Referer` (T9.1). Відбитки вмикають атестацію, її робить T9.3 | Людина підключає телефон посиланням (device link, invite, recovery) |
| B4 | Посилання на Google Play у вебі й discovery (лише косметика) | `fh:internal/core/applinks.go:126-139` (лише `apps.apple.com`); `gk:ui/src/features/account/ConnectApp.tsx:24` (на Android кнопки сховано) | Поле для Play URL (не виправляємо) | Нічого не робимо: додаток працює і без цього |

**Рішення користувача (12.12.2026).** Листа власнику family-hub не шлемо. Блокери B1, B2 і B3 виправляємо самі в коді
devXpro/family-hub і devXpro/mcp-gatekeeper, потім подаємо туди PR. Над цим працюють окремі агенти в окремих
worktree, у гілках `android-devices` і `android-push` (family-hub) та `android-key-attestation` (mcp-gatekeeper).
Відповідність гілок і блокерів:
- `android-devices` (family-hub) виправляє B2 і реєстрацію Android-пристрою, на якій стоїть B1;
- `android-push` (family-hub, поверх `android-devices`) виправляє B1;
- `android-key-attestation` (mcp-gatekeeper) виправляє B3; після релізу gatekeeper у family-hub потрібна ще невелика
  зміна конфігурації.

**Стан на 27.12.2026.** Таблиця вище — стан v1.16.0; подробиці — [android/etalon-v1.22.0.md](android/etalon-v1.22.0.md).
- B1 і B2 знято у v1.22.0 ([family-hub #15](https://github.com/devXpro/family-hub/pull/15),
  [family-hub #14](https://github.com/devXpro/family-hub/pull/14)): хаб приймає Android, коли `FH_APP_BUNDLES` називає
  `android:<applicationId>`. Для пушів ще потрібен relay з Firebase-проєктом.
- B3 і B5 знято у v1.23.0 (`dd9c9cf`, gatekeeper v0.13.0): Android Key Attestation вмикає `FH_APP_ANDROID_CERT_DIGESTS`, а
  Custom Tab отримує `/connect-app` лише разом із цими відбитками. Застосунок робить атестацію з T9.3; повний вхід на
  справжньому телефоні ще не перевірено.

Це серверна робота: вона окрема і **не входить у години цього плану**. Форк, пуш чи PR в ті репозиторії робимо лише за прямим словом користувача.

**Від чого етапи 7–9 залежать насправді.** Написати виправлення мало: Android-функція запрацює, коли виконано все:
1. PR прийнято власником відповідного репозиторію (рішення за ним, строку ми не знаємо).
2. Вийшов реліз: хаба (B1, B2) або gatekeeper (B3). Gatekeeper входить у хаб через `fh:go.mod`, тож для B3 потрібен
   ще й реліз хаба з оновленим gatekeeper.
3. Користувач оновив свій хаб до цього релізу.
4. Лише для пушів: працює окремий relay з FCM-відправником і Firebase-проєктом. У гілці `android-push` закладено вимогу,
   щоб хаб міг слати Android-пуші через окремий relay, бо Firebase-проєкт належить тому, хто випускає Android-додаток.
   Хто саме його тримає і за чий рахунок, не вирішено.

Етапи 0–6 від цього не залежать: вони працюють з хабом v1.16.0 як є.

### Рішення для Єгора

Рішення «форк чи окремий репозиторій» уже закрите: окремий репозиторій `ergoTech/family_hub-android`.

| # | Рішення | Рекомендація | Чому |
|---|---|---|---|
| D1 | `applicationId` | **`com.devxpro.familyhub`** (рішення власника 27.12.2026), той самий, що bundle id iPhone-застосунку; для debug-збірок суфікс `.debug` | Ідентифікатор не можна змінити після публікації. Він же піде в `FH_APP_BUNDLES=android:<id>` (B1) |
| D2 | Google Play і Firebase | Акаунт Play Console: так, із внутрішнім тестуванням від етапу 1. Firebase: **ні, доки немає relay для B1** (див. розділ 4) | Firebase SDK без relay нічого не дає, а додаток без Google-залежностей працює і на телефонах без Play services. Перший реліз у Play вимагає target API 36 (див. 6.1) |
| D3 | Wear OS | Окремого додатка не робимо | Коли з'являться пуші, звичайні сповіщення телефона дзеркаляться на годинник самі, без коду; дзвінки через Core-Telecom можна відповідати з годинника. Аналога `watchos` на сервері немає |
| D4 | Вигляд | **Material 3** з кольорами бренду з веб-токенів; IA, тексти й поведінка 1:1 з `ios/design/IA.md` | Liquid Glass на Android не відтворити; Android-люди чекають Android-патернів; менше коду |
| D5 | minSdk | **30** (88,2 % пристроїв); ключі пристрою вмикаємо лише на API 31+ | API 30 дає ключ, який вимагає біометрію чи PIN на кожне використання, з `CryptoObject` (як iOS `deviceOwnerAuthentication`); апаратний ECDH з'являється лише з API 31 |
| D6 | Синхронізація ключів входу | Ключі не виходять за межі пристрою: Keystore без експорту | На iOS ключ синхронізується iCloud-ом, на Android такого аналога немає. Новий телефон підключають device link-ом зі старого або recovery link-ом. Block Store дав би синхронізацію лише ціною програмного ключа |

**Користувач затвердив рекомендації D1–D6 (12.12.2026).** Значення `applicationId` (D1) остаточне з 27.12.2026:
`com.devxpro.familyhub`.

**Рішення користувача (15.12.2026): Android — не копія iPhone.** Там, де в Android є своя конвенція (системний і
predictive back, кнопка «вгору», дозволи, BiometricPrompt, Material 3, тексти з термінами Android і Google), додаток
іде за Android; відмінності від iOS нормальні й записуються в PR (розділ «Відмінності від iOS»). Контракти сервера
(`fh:docs/CONTRACT.md`, `fh:docs/PUSH.md`, `gk:docs/NATIVE.md`) обов'язкові, як і раніше. Це уточнює D4: IA й тексти
беремо з iOS, але не там, де вони суперечать Android.

### Етапи й оцінка

Оцінка — це години роботи агента.

| Етап | Що можна запустити й побачити | Залежить від блокера | Год |
|---|---|---|---|
| 0. Каркас і FakeHub | APK в емуляторі: привітання O1 і оболонка з вкладками на FakeHub; CI зелений | ні | 28 |
| 1. Вхід у справжній хаб | Скануєте QR device link із вебу хаба v1.16.0, підтверджуєте відбитком, бачите своє ім'я; тест-вектори зелені | ні | 62 |
| 2. Сім'я, хаби, офлайн | Вкладка Сім'я (F1–F13), кілька хабів, банер «немає зв'язку», запуск зі знімка | ні | 46 |
| 3. Сервіси і вкладки модулів | Сервіси C1–C4, вкладки модулів, форми, sealed-налаштування | ні | 52 |
| 4. Адмінка | Вкладка Адмін A1–A13 для суперадміна | ні | 36 |
| 5. Підтвердження без пушу | Банер підтверджень і аркуш: схвалити `requires: any`, відхилити будь-яке | ні | 16 |
| 6. Мови, доступність, реліз | 13 мов, RTL, TalkBack; підписаний AAB у внутрішньому тестуванні Play | ні | 32 |
| **Без блокерів разом** | | | **272** |
| 7. Пуші й дзвінки | Сповіщення модулів, дзвінок на заблокованому екрані | **B1** | 58 |
| 8. Ключі пристрою | Підтвердження `requires: device`, форми `seal: device` | **B2** (B1 не обов'язковий) | 42 |
| 9. App connect | «Увійти через сайт хаба» в Custom Tab | **B3** або хаб з `none` | 16 |
| **Разом** | | | **388** |

Години етапів 7–9 — це лише Android-клієнт. Серверні виправлення B1–B3 (гілки з розділу «Блокери») — окрема робота
поза цими годинами. Готовий клієнт етапів 7–9 не запрацює, доки не виконано чотири умови з розділу «Блокери»: PR
прийнято, реліз вийшов, користувач оновив хаб, а для пушів ще й працює relay з Firebase.

Картки по порядку лежать у [TASKS.md](TASKS.md).

---

## 2. Інвентаризація iPhone-додатка

Розмір:
- Сам додаток: ~23 900 рядків Swift (`ios/FamilyHub`, `ios/Shared`, `ios/FamilyHubNotifications`).
- HubKit: 14 683 рядки, з них Fakes 3 668.
- Тести: 10 463 рядки.

Найбільші частини додатка: Адмін 4 342 рядки, Сім'я 4 186, Сервіси 3 287, Model 2 889.

Специфікація екранів за їхніми ID (O1…A13) лежить у `ios/design/IA.md`, 1 403 рядки. Її беремо за джерело для
Android.

Застереження щодо джерел:
- Рядки екранів, які я не відкривав сам, узяті з інвентаризації агентів. Я вибірково їх звірив: `RootView`,
  `ShellView`, `FamilyTab`, `Onboarding`, `ConfirmViews`.
- Кожен виклик хаба йде через `ActiveHub.call` (`ios/FamilyHub/Model/ActiveHub.swift:139-167`):
  - на `403 step_up_required` він робить step-up і повторює виклик;
  - на `401 no_session` входить знову;
  - збої зв'язку віддає банеру.

  На Android це один `HubCaller` із тією самою поведінкою.

### 2.1 Цілі, можливості, Info.plist

| iOS | Джерело | Android | Оцінка |
|---|---|---|---|
| Додаток `com.devxpro.familyhub`, iOS 26, лише iPhone, лише портрет | `ios/project.yml:9,32,82,95-96` | `applicationId` (D1), телефон; портрет на старті, планшети потім | адапт. |
| Notification Service Extension: розшифровує й переписує сповіщення | `ios/FamilyHubNotifications/NotificationService.swift:12-45` | `FirebaseMessagingService` у тому ж процесі | **блокер B1** |
| Watch-додаток і його розширення | `ios/project.yml:150-244` | не робимо (D3) | — |
| Пуші й time-sensitive; critical alerts немає | `ios/FamilyHub/FamilyHub.entitlements:5-8` | канали сповіщень `IMPORTANCE_HIGH` | **блокер B1** |
| `UIBackgroundModes: voip` (PushKit) | `ios/FamilyHub/Info.plist:51-54` | FCM high-priority, Core-Telecom, FGS `phoneCall` | **блокер B1** |
| Keychain-групи, зокрема спільна з розширенням | `ios/FamilyHub/FamilyHub.entitlements:9-13` | один процес; Keystore + файли в `noBackupFilesDir` | адапт. |
| Немає Associated Domains і universal links (ця відсутність навмисна) | `ios/README.md:814-819` | App Links теж не робимо: на сервері немає `assetlinks.json` (`fh:internal/wellknown/wellknown.go:29-33`) | 1:1 |
| Схема `familyhub://` | `ios/FamilyHub/Info.plist:21-33` | `intent-filter` на `familyhub://open` і `familyhub://connect` | 1:1 |
| Рядки `NSFaceIDUsageDescription`, `NSCameraUsageDescription` | `ios/FamilyHub/Info.plist:42-45` | дозвіл `CAMERA` під час виконання; для біометрії дозвіл не потрібен | адапт. |
| App Attest без entitlement | `ios/README.md:263-266` | Android Key Attestation (T9.3) | адапт. |

### 2.2 Екрани

API-шляхи наведено за `ios/HubKit/Sources/HubKit/Client/HubClient.swift`, далі HC; номери рядків там же. Позначка
[SU] означає, що виклик може вимагати step-up.

**Корінь, онбординг, вхід**

| Екран | Джерело | API хаба | Android | Оцінка |
|---|---|---|---|---|
| RootView: O1 або активний хаб, тости, аркуш підтвердження, Farewell | `ios/FamilyHub/App/RootView.swift:6-45` | — | `AppRoot` у Compose | 1:1 |
| ActiveHubView: станів п'ять (starting, connecting, problem, signedOut, ready) | `RootView.swift:64-102` | `GET /.well-known/family-hub` (`Discovery/Discovery.swift:218`), `GET /api/me` (HC:287) | той самий автомат станів | 1:1 |
| O1 Welcome: «Ваші хаби», «Сканувати», «Вставити», «Вже маю вхід» | `ios/FamilyHub/UI/Onboarding/OnboardingStack.swift:50-90` | — | «Ваші хаби» беремо з локальних ключів Keystore: iCloud немає (D6) | адапт. |
| O1a: адреса хаба | `OnboardingStack.swift:158-192`; `ios/FamilyHub/Model/HubAddress.swift:20-36` | — | `KeyboardType.Uri`; той самий парсер | 1:1 |
| O2: QR-сканер (VisionKit) | `ios/FamilyHub/UI/Onboarding/ScannerSheet.swift:8-167` | — | CameraX 1.7.0 + декодер ZXing 3.5.4 | адапт. |
| O2b: вставка після `familyhub://open` | `OnboardingStack.swift:201-234` | — | кнопка «Вставити» читає буфер обміну лише після натискання; після використання `clearPrimaryClip()` | адапт. |
| O3–O6 LinkFlow: welcome, name, family, passkey, done; види invite, owner, device, recovery | `ios/FamilyHub/UI/Onboarding/LinkFlowView.swift:5-111` | `POST /api/auth/token` (HC:229), `register/begin` і `/finish` (HC:243-251) | 1:1. **На Android це шлях для хаба з атестацією** (T9.3: сторінка спалила б посилання до перевірки атестації) і без `app_connect`; хаб з `app_connect` без атестації відкриває `/join` у Custom Tab (T9.1) | 1:1 |
| Повноекранні проблеми G3, G4–G4c | `LinkFlowView.swift:248-398` | discovery | 1:1; є ще «немає блокування екрана» після App connect | 1:1 |
| O7: вхід | `ios/FamilyHub/UI/Onboarding/SignInView.swift:6-100`; `ios/FamilyHub/Model/Onboarding.swift:497-588` | `login/begin` і `/finish` (HC:254-259) | 1:1. Кнопка «Увійти через сайт хаба» на хабі з `android_key_attestation` або без атестації | 1:1 |
| Дозвіл на пуші | `ios/FamilyHub/UI/Onboarding/PushPermissionView.swift:6-34` | — | `POST_NOTIFICATIONS` (API 33+) | **блокер B1** |
| Вибір акаунта, коли тут ключі кількох людей | `ios/FamilyHub/Model/Ceremonies.swift:52-62` | — | діалог | 1:1 |
| O10: повідомлення про відновлення доступу | `ios/FamilyHub/UI/Family/RecoveryNoticeSheet.swift:69` | `GET/DELETE /api/account/connections` [SU], `DELETE /api/me/recovery-notice` (HC:291) | bottom sheet | 1:1 |

**Оболонка, Сім'я, хаби**

| Екран | Джерело | API | Android | Оцінка |
|---|---|---|---|---|
| ShellView: вкладки модулів, Сервіси, Сім'я, Адмін (лише суперадмін); бейджі | `ios/FamilyHub/UI/Shell/ShellView.swift:6-88` | `GET /api/account`; для суперадміна ще `/api/admin/modules` і `/alerts` кожні 60 с | `NavigationBar` M3; понад 5 пунктів — «Ще» | адапт. |
| ConnectionBanner: «Немає з'єднання» / «Хаб не відповідає» | `ios/FamilyHub/UI/Common/ConnectionBanner.swift:5`; `ios/FamilyHub/Model/HubConnection.swift:43-46,97-107` | discovery | `ConnectivityManager.NetworkCallback`; повтори через 2, 5, 10, 30 с | 1:1 |
| F1 Сім'я: я, хаб, люди, сповіщення, безпека, мова, вигляд, журнал, вихід, видалення | `ios/FamilyHub/UI/Family/FamilyTab.swift:6-264` | `GET /api/me`, `/api/account`, `/api/me/passkeys`, `/api/me/sessions` | пункт «Сповіщення» лише за умови `push` (`FamilyTab.swift:70`); на Android він інформаційний; мова відкриває `ACTION_APP_LOCALE_SETTINGS` | 1:1 |
| F2 Запрошення: QR, копіювати, поділитися | `ios/FamilyHub/UI/Family/InviteSheet.swift:48` | `POST /api/account/invites` [SU] | QR генеруємо (ZXing core) + `ShareSheet`; копіюємо з `EXTRA_IS_SENSITIVE` | 1:1 |
| F3 Людина, F4 Відновлення | `PersonSheet.swift:7`; `RecoveryView.swift:101,240` | `DELETE /api/account/members/{id}` [SU]; `POST/DELETE …/members/{id}/recovery`; `/api/admin/owners/{id}/recovery` | — | 1:1 |
| F5–F7 Ключі входу, перейменування, «Підключити пристрій» | `ios/FamilyHub/UI/Family/PasskeysView.swift:19,191,332` | `/api/me/passkeys*` [SU], `/api/me/device-links*` [SU] | F7 для Android головний: так підключають наступний телефон | 1:1 |
| F8 Сеанси | `SessionsView.swift:76` | `GET/DELETE /api/me/sessions*`, `POST /api/me/sessions/revoke` [SU] | — | 1:1 |
| Сповіщення й дзвінки | `ios/FamilyHub/UI/Family/NotifySettingsView.swift:6` | `/api/me/notify*`, `/api/me/devices*` | без B1 лише перемикачі модулів (`PUT /api/me/notify/{module}`; маршрут не вимагає сесії додатка: `fh:internal/notify/switches.go:118-135`) і пояснення | **блокер B1** (частково) |
| F10 Вигляд, F11 Журнал, F12/F13 Видалення і Farewell | `AppearanceView.swift:31`; `AuditView.swift:140,232`; `DeleteView.swift:58,161` | `/api/account/audit`, `/api/admin/audit`, `DELETE /api/account` [SU] | — | 1:1 |
| S1 Хаб: інформація, перемикач хабів, видалення, «Додати хаб» | `ios/FamilyHub/UI/Hubs/HubSettingsView.swift:6`; `ios/FamilyHub/Model/AppModel.swift:110-143` | — | — | 1:1 |

**Сервіси й вкладки модулів**

| Екран | Джерело | API | Android | Оцінка |
|---|---|---|---|---|
| C1 Сервіси | `ios/FamilyHub/UI/Services/ServicesTab.swift:6`; `ServicesModel.swift:68-69` | `GET /api/account`, `/connections`, `…/modules/{id}/setup` і `/status`, `/api/account/icons*` | — | 1:1 |
| C2 Сервіс: відкрити, закріпити, підключити асистента, увімкнути, доступ, вийти | `ios/FamilyHub/UI/Services/ServiceView.swift:9` | `PUT /api/me/tabs/{id}`, `…/enable` і `/disable` [SU], `DELETE /api/account/connections/{id}` | — | 1:1 |
| C3 Налаштування: поля text, secret, sealed, datetime | `SetupSheet.swift:6`; `SetupForm.swift:33`; `FieldRow.swift:103` | `GET/PUT …/modules/{id}/setup` [SU] | sealed = RSA-OAEP-256 (6.6) | 1:1 |
| Доступ | `ios/FamilyHub/UI/Services/AccessSheet.swift:25` | `PUT …/modules/{id}/access` [SU] | — | 1:1 |
| BrowserKeyStep: дає браузеру passkey, щоб він міг відкрити `/consent` асистента | `ios/FamilyHub/UI/Services/BrowserKeyStep.swift:5,60` (позначено «pending owner decision») | `POST /api/me/device-links` [SU] | Custom Tab на `/join#t=…`; Chrome зберігає passkey у Google Password Manager | адапт. |
| C4 Підключення асистента (ChatGPT, Claude) | `ios/FamilyHub/UI/Services/AssistantConnect.swift:16-211`; `ChatGPTSheet.swift` | — | для ChatGPT iOS у v1.16.0 показує аркуш із кроками й адресою, без посилання; Custom Tabs; `ACTION_VIEW` на claude.ai (не перевірено, чи відкриється застосунок Claude) | адапт. |
| Вкладка модуля: секції, свайп-дії, меню, `refresh_after` | `ios/FamilyHub/UI/ModuleTabs/ModuleTabView.swift:6-84`; `ModuleTabList.swift:44` | `GET …/modules/{id}/tab?lang=`, `POST …/tab/action` | свайп через `SwipeToDismissBox`, меню довгим натисканням; іконки SF Symbols замінюємо на lucide чи Material за `fh:docs/snippets/tab-icons.json` | адапт. |
| Форма модуля | `ios/FamilyHub/UI/ModuleTabs/ModuleFormSheet.swift:11` | `GET/POST …/forms/{form}` | 1:1; поля `seal: device` упираються в B2 | 1:1 / B2 |

**Адмінка** (лише суперадмін)

| Екран | Джерело | API | Оцінка |
|---|---|---|---|
| A1 Головна, A2 Створити сім'ю, A3 Сім'я, A4 Збережені дані | `ios/FamilyHub/UI/Admin/AdminTab.swift:58,140`; `AdminFamilies.swift:9,120,253` | `/api/admin/accounts*`, `/api/admin/owners/{id}/recovery`, `/api/admin/modules/kept` | 1:1 |
| A5 Розгортання, A10 Задача | `AdminDeploy.swift:10,212`; `AdminJobs.swift:10` | `POST /api/admin/modules/plan`, `…/{id}/deploy`, `GET /api/admin/jobs/{id}` (опитуємо щосекунди) | 1:1 |
| A6–A9 Сторінка модуля, видимість, секрети, видалення | `AdminModulePage.swift:7,346,399,480` | `…/{id}/start` \| `stop` \| `rollback`, `/visibility`, `/secrets`, `DELETE …/{id}?data=` | 1:1 |
| A11 Тривоги й Telegram, A12 Allowlist, A13 Журнал хаба | `AdminSystem.swift:9,187,259` | `/api/admin/alerts*`, `/api/admin/allowlist`, `/api/admin/audit` | 1:1 |

**Підтвердження**

| Екран | Джерело | API | Android | Оцінка |
|---|---|---|---|---|
| ConfirmBanner: опитування кожні 20 с | `ios/FamilyHub/Confirm/ConfirmViews.swift:5,57` | `GET /api/me/confirms` | 1:1 | 1:1 |
| ConfirmSheet для `requires: any` | `ios/FamilyHub/Confirm/ConfirmSheet.swift:9` | `GET /api/me/confirms/{id}`; `POST /api/me/confirms/{id}` (схвалення після step-up, `fh:docs/PUSH.md:487-492`) | **На iOS цього шляху немає**: iPhone схвалює лише як пристрій, а сесія вміє тільки відхилити (`HC:504-506`). Цей шлях узятий із вебу | адапт. |
| ConfirmSheet для `requires: device`, бандли, конверти, довіра отримувачу | `ConfirmSheet.swift`; `ConfirmSheetModel.swift`; `ios/FamilyHub/Confirm/ConfirmCenter.swift:10` | `/api/notify/public/v1/confirms/{id}` і `/answer` | — | **блокер B2** |

### 2.3 Сценарії

| Сценарій | iOS | Android на стандартному хабі |
|---|---|---|
| QR `/join#t=…` | сканер, далі LinkFlow; на хабі з `app_connect` відкриває аркуш App connect (`ios/FamilyHub/Model/Onboarding.swift:226-233`) | сканер, далі **пряме погашення** токена; на хабі з `app_connect` без атестації — `/join` у Custom Tab (T9.1) |
| Вставлене посилання | `PasteButton`, буфер очищається, якщо не змінився (`ios/FamilyHub/Model/LinkInput.swift:45-55`) | кнопка «Вставити», `clearPrimaryClip()`; з Chrome на тому ж телефоні посилання приходить через «Поділитися» (`gk:ui/src/components/invite.tsx:36`) як `ACTION_SEND` |
| Введена адреса, далі O7 | вхід наявним ключем або App connect | вхід наявним ключем; немає ключа — «Увійти через вебсайт хаба» там, де App connect доступний, інакше підказка «Підключіть пристрій» із вебу чи іншого телефона |
| `familyhub://open?hub=…&kind=…` | `ios/FamilyHub/Model/AppModel.swift:333-365` | 1:1; токенів посилання не несе (`gk:docs/NATIVE.md`, «App links») |
| App connect + App Attest | `ios/FamilyHub/Model/AppConnectFlow.swift:40-115` | з Android Key Attestation (T9.3) або без атестації, у Custom Tab |
| Step-up, повторний вхід | `ActiveHub.swift:566-639` | 1:1, через BiometricPrompt |
| Реєстрація пушів | `ios/Shared/PushRegistrar.swift:28-124`; `ios/FamilyHub/Push/PushCenter.swift:141-251` | **блокер B1** |
| Дзвінки: CallKit, опитування, озвучення | `ios/Shared/CallCoordinator.swift:54-90`; `ios/Shared/CallSpeaker.swift` | **блокер B1**; потім Core-Telecom 1.1.0 + `TextToSpeech` |
| Годинник | `ios/FamilyHub/Push/WatchBridge.swift`; `ios/Shared/Watch*.swift` | не робимо (D3) |

### 2.4 Фонова поведінка

| iOS | Джерело | Android |
|---|---|---|
| NSE відкриває `r`/`s`, ставить заголовок, групу, рівень; дублі гасить | `ios/FamilyHub/Push/AlertContent.swift:24-87` | B1: `onMessageReceived` розшифровує data-повідомлення й будує сповіщення |
| PushKit будить додаток, звідти дзвінок у CallKit | `ios/Shared/CallKitSystem.swift:24-35,172-209` | B1: FCM high-priority, `CallsManager.addCall`, CallStyle протягом 5 с |
| Silent pushes | немає (`ios/FamilyHub/Info.plist:51-54`) | не потрібні |
| Знімок офлайн: ≤4 МіБ, ≤16 файлів, захист `complete`, без бекапу | `ios/README.md:458-500`; `ios/HubKit/Sources/HubKit/Snapshot/SnapshotStore.swift:4-88` | `noBackupFilesDir`, AES-GCM із ключем Keystore, `allowBackup=false` |
| Оновлення при поверненні; discovery повторно після 300 с | `ios/FamilyHub/UI/Shell/ShellView.swift:70-86`; `ActiveHub.swift:237-255` | `ProcessLifecycleOwner` ON_START |
| Опитування на передньому плані: бейджі 60 с, адмінка 60 с, банер 20 с, вкладка `refresh_after`, задача 1 с | `ShellView.swift:61-69`; `ConfirmViews.swift:57` | 1:1, лише поки екран на передньому плані; WorkManager у фоні не використовуємо |

### 2.5 Локалізація

- Додаток має 13 мов: en (джерело), uk, de, pl, es, fr, it, pt-BR, nl, tr, ar (RTL), zh-Hans, zh-Hant
  (`ios/README.md:872-894`).
- Таблиці додатка у v1.11.0 містили 857 ключів; у v1.16.0 — 947 і ще 285 у `DemoContent` (вміст демо, ключі там —
  англійські тексти). За v1.11.0, зокрема:
  - `Localizable` 176;
  - `Admin` 229, із них 6 плюральних;
  - `Family` 207;
  - `Services` 100, із них 1 плюральний;
  - `Confirm` 70;
  - `Push` 36;
  - `ModuleTabs` 19;
  - `Watch` 17 і `InfoPlist` 3 (ці дві на Android не потрібні).
- ~65 рядків згадують iPhone, Face ID, Safari, iCloud чи Settings, і для них потрібні Android-варіанти. Android-текст
  іде під тим самим ім'ям ресурсу з `tools/android-wording.json` (T6.1); нові рядки лише для Android — у
  `strings_android.xml`.
- Перевірки `ios/FamilyHubTests/LocalizationTests.swift` (14 тестів) переносимо як JVM-тест над `res/values*`.

### 2.6 HubKit → Kotlin

Мапінг модулів: див. 6.4.

---

## 3. Сумісність зі стандартним хабом v1.16.0

Відповідь «так» означає: працює без жодних змін, із типовою конфігурацією.

| Можливість | Працює? | Доказ |
|---|---|---|
| Discovery `/.well-known/family-hub` | так | `fh:internal/wellknown/wellknown.go:57-90,137-146`; `gk:auth/apps.go:142-163` |
| Нативна сесія (`Authorization: Session`, `session_transport: "header"`) | так | `fh:internal/gatekeeper/gatekeeper.go:125`; `gk:auth/native.go:51-74` (відхиляються лише браузерні `Origin`/`Sec-Fetch-*`) |
| Автентифікатор додатка: ES256, `fmt: none`, origin = `public_url` | так | `gk:auth/passkey.go:24-40`; `gk:docs/NATIVE.md`, «What the server checks» (AAGUID не перевіряється; `none` без `attStmt`) |
| AAGUID ↔ назва ключа, Product ↔ назва сеансу | так (лише підказка) | `fh:internal/gatekeeper/gatekeeper.go:105-107`; `gk:auth/names.go:142` (Android є в таблиці платформ) |
| Invite (owner, member), device link, recovery link: пряме погашення | **так, без атестації** | `gk:auth/register.go:294,356`; атестація лише в `gk:auth/appconnect.go:166` |
| QR, копіювання й «Поділитися» для device link, invite, recovery у вебі | так, на всіх платформах | `gk:ui/src/components/invite.tsx:20-100` |
| Вхід і step-up наявним ключем | так | `gk:auth/login.go:36-45` |
| App connect (`/connect-app`, обмін коду) | **ні** за типових налаштувань; так, якщо `FH_APP_ATTEST_APP_IDS=none` (`FH_APP_SCHEME` за замовчуванням `familyhub`; `FH_APP_CONNECT=off` вимикає) | `fh:internal/gatekeeper/authconfig.go:30,58-64`; `gk:auth/appconnect.go:166-176`; `fh:internal/config/config.go:84` |
| Платформні passkeys Android (Credential Manager, origin `android:apk-key-hash:…`) | ні; нам не потрібно | `gk:auth/apps.go:67-88` (`ExtraOrigins` приймає лише `https://`) |
| Android App Links на `/join` | ні; нам не потрібно | `fh:internal/wellknown/wellknown.go:29-33` (лише AASA) |
| API акаунта, сім'ї, сервісів, вкладок, форм, адмінки | так | ті самі обробники для будь-якої сесії: `gk:docs/NATIVE.md`, «The application's own routes» |
| Sealed-поля налаштувань і форм (`seal: hub`), RSA-OAEP-256 | так | `fh:pkg/contract/sealed/sealed.go:75-87,156` |
| Форми з `seal: device` | **ні** (B2) | `fh:internal/tabs/forms.go:333` → `fh:internal/notify/confirms.go:307-332` (agree-ключі лише з `ios`, `:328`); `:808-814`. Перевірка `forms.go:266-267` Android пропускає: `fromApp` (`forms.go:366`) дивиться лише на `Session.Kind == SessionApp` |
| Реєстрація пуш-пристрою | **ні** (B1) | `fh:internal/notify/devices.go:124-127,249-262`; `fh:internal/notify/config.go:74-75` |
| Сповіщення модулів | **ні** (B1); маршруту для опитування немає | `fh:internal/notify/http.go:48-66` |
| Дзвінки | **ні** (B1); `cap` приходить лише в пуші | `fh:docs/PUSH.md:374-400`; `fh:internal/notify/http.go:60-62` |
| Перемикачі сповіщень модулів | так (без пушів сенсу мало) | `fh:internal/notify/http.go:53-54` |
| Список підтверджень | так | `fh:internal/notify/http.go:55`; `fh:docs/PUSH.md:475-480` |
| Схвалити `requires: any` без бандла | так, після step-up | `fh:internal/notify/confirms.go:744-798`; `fh:docs/PUSH.md:487-492` |
| Відхилити будь-яке підтвердження | так | `fh:internal/notify/confirms.go:760-776` (рішення `denied` step-up не вимагає) |
| Схвалити `requires: device`, бандл, отримувача | **ні** (B2) | `fh:internal/notify/confirms.go:263,328` |
| Посилання на Play у discovery й вебі | ні (B4, косметика) | `fh:internal/core/applinks.go:63,126-139`; `gk:ui/src/features/account/ConnectApp.tsx:24` |
| Web Push, SSE | ні; не потрібно | grep `VAPID`, `PushManager`, `text/event-stream`: збігів немає |

---

## 4. Блокери детально

### B1. Пуші

**Що заблоковано.**
- Реєстрація пристрою (`PUT /api/me/devices/{id}`).
- Сповіщення модулів.
- Дзвінки з озвученням.
- Пуш про нове підтвердження.
- Тестові пуші з налаштувань.

**Доказ.**
- `fh:internal/notify/devices.go:249-250`: `platform must be ios or watchos`.
- `fh:internal/notify/devices.go:261-262`: name `iPhone`/`Apple Watch`.
- `fh:internal/notify/devices.go:124-127`: новий пристрій мусить мати `voip_token`.
- `fh:internal/notify/config.go:66-82`: `FH_APP_BUNDLES` лише `ios:`/`watchos:`; `android:…` зупиняє хаб, що
  перевіряє `fh:internal/config/config_test.go:314`.
- Relay працює лише через APNs: `fh:cmd/pushrelay/main.go:10-13,157-163`, `fh:internal/pushrelay/wire.go:56-63`.
- `fh:docs/PUSH.md:14-17`: «Apple delivers pushes only to an app from the key of the developer team».

**Найменша зміна сервера.**
1. Платформа `android` з одним `fcm_token` замість двох APNs-токенів.
2. Назва пристрою, наприклад `Android phone`.
3. `FH_APP_BUNDLES=…,android:<applicationId>`.
4. Відправник FCM HTTP v1 у relay. Він авторизується OAuth-токеном сервісного акаунта Firebase-проєкту додатка
   (https://firebase.google.com/docs/cloud-messaging/auth-server).
5. Пейлоад той самий: `{"r","s"}` у data-only повідомленні.
   - FCM обмежує повідомлення 4096 байтами разом із ключами
     (https://firebase.google.com/docs/cloud-messaging/customize-messages/set-message-type).
   - Виклик сьогодні може мати до 5120 байт (`fh:docs/PUSH.md:254`), тож Android-виклик треба обмежити.

**Ризик FCM.** High-priority повідомлення, після яких не з'являється видиме сповіщення, FCM знижує в пріоритеті
(https://firebase.google.com/docs/cloud-messaging/android/message-priority). Тому кожен пуш мусить закінчуватися
сповіщенням, як на iOS із NSE.

**Що робимо, поки виправлення немає.**
- Без Firebase SDK у збірці.
- Підтвердження опитуємо, поки додаток відкритий, як веб: `fh:web/src/lib/queries.ts:111-122`.
- Розділ «Сповіщення й дзвінки» показує перемикачі модулів і пояснення.

**Відкинуті варіанти.**
- *Зареєструватися як `ios`.* Сервер цього не перевіряє, але пристрій показувався б як «iPhone», і це обман
  платформи.
- *Поллінг через WorkManager у фоні.* Дзвінкам він не допоможе, бо `cap` є лише в пуші, а сеанс тримав би живим
  12 год.

### B2. Ключі пристрою

**Знято** у family-hub v1.22.0 (https://github.com/devXpro/family-hub/pull/14): хаб приймає `keys` від `android`-пристрою, якщо
`FH_APP_BUNDLES` називає `android:<applicationId>`. Нижче — стан v1.16.0.

**Що заблоковано.**
- Підтвердження `requires: device`.
- Бандли й конверти для отримувача (Vault і схожі).
- Форми з полями `seal: device`.
- Список довірених отримувачів.

**Доказ.**
- `canConfirm` вимагає `PlatformIOS`: `fh:internal/notify/confirms.go:258-266`.
- Пошук agree-ключа: `fh:internal/notify/confirms.go:328`.
- `setKeys`: «keys are for an iPhone only»: `fh:internal/notify/confirms.go:808-814`.
- Форми: бандл приймається, лише якщо його `kid` є серед agree-ключів людини (`HoldsAgreeKey`, `fh:internal/tabs/forms.go:333`). Ці ключі `AgreeKIDs` збирає лише з `ios`-пристроїв (`fh:internal/notify/confirms.go:307-332`, рядок `:328`). Вхідна перевірка `fh:internal/tabs/forms.go:266-267` Android не блокує: `fromApp` (`:366`) перевіряє лише, що сесія належить додатку (`Session.Kind == SessionApp`), а Android-сесія така сама. Від iPhone там лише текст помилки.

**Найменша зміна.**
- Приймати `keys` від `android`-пристрою в трьох місцях `fh:internal/notify/confirms.go`: `canConfirm` (`:263`), `AgreeKIDs` (`:328`) і `setKeys` (`:808-814`). `fh:internal/tabs/forms.go` змінювати не треба.
- Бажано дозволити пристрій без пуш-токена: додаток знаходить підтвердження через список
  (`GET /api/me/confirms/{id}?device=` віддає `cap` власній сесії пристрою, `fh:docs/PUSH.md:481-486`).

**Що робимо, поки виправлення немає.**
- Схвалюємо `requires: any` через сесію, відхиляємо будь-яке.
- Device-форма пояснює, що її заповнюють на iPhone.
- Криптографію (6.6) робимо й тестуємо на векторах уже на етапі 1, щоб етап 8 був лише підключенням.

### B3. App connect

**Що заблоковано.**
- «Увійти через сайт хаба» на телефоні без ключа.
- Відкриття `/join` через аркуш зі згодою.

**Доказ.**
- `FH_APP_ATTEST_APP_IDS` за замовчуванням дорівнює `V79UBK43S9.com.devxpro.familyhub`
  (`fh:internal/gatekeeper/authconfig.go:13-15,30`). Порожнє значення означає те саме (`:57-61`).
- Приймаються лише Apple-формати (`:19,69-71`).
- Обмін перевіряє атестацію перед кодом (`gk:auth/appconnect.go:166-176`).
- Формат `apple-appattest` і корінь Apple: `gk:docs/NATIVE.md`, «App Attest».

**Найменша зміна.** Android Key Attestation у `auth.AppAttest`:
- ключ Keystore з `setAttestationChallenge(clientDataHash)` і тим самим `mcp-gatekeeper-app-connect-v1`;
- ланцюжок до коренів Google; новий корінь підписує з 2026-02-01
  (https://developer.android.com/privacy-and-security/security-key-attestation);
- пакет і дайджест підпису з `attestationApplicationId` (https://source.android.com/docs/security/features/keystore/attestation).

**Контракт уже є** в gatekeeper v0.11.0: `docs/NATIVE.md`, «Android Key Attestation», і `auth/androidattest.go`. Обмін
приймає `attestation_format: "android-key"` і `certificate_chain`; discovery каже `android_key_attestation: true`, коли
перевірку ввімкнено. Хаб v1.22.0 цієї опції не вмикає; з v1.23.0 її вмикає `FH_APP_ANDROID_CERT_DIGESTS`.

Play Integrity standard для цього не підходить: токен розшифровує лише сервер Google
(https://developer.android.com/google/play/integrity/standard), а `gk` навмисно не ходить до сторонніх сервісів.

**Що робимо на хабі без цього налаштування.**
- Додаємо телефон через device link (QR чи «Поділитися»), invite або recovery.
- На хабі з `none` у Custom Tab працює `/join`; `/connect-app` — ні (B5).

Заміряно на Android 16 (API 36), Chrome 159.0.8154.112, хаб `8b0179f` (T9.1, 27.12.2026). Перший запит Custom Tab:

| Як відкрито | `Sec-Fetch-Site` | `Referer` |
|---|---|---|
| `CustomTabBrowser.open` без додаткових полів | `cross-site` (`Sec-Fetch-Mode: navigate`, `Sec-Fetch-Dest: document`, `Sec-Fetch-User` немає) | немає |
| з `Intent.EXTRA_REFERRER` = `android-app://<package>` | `cross-site` | `android-app://<package>/`, зі слешем у кінці |
| з `CustomTabsSession`, без `EXTRA_REFERRER` | `cross-site` | той самий |

- Хаб `8b0179f` на `cross-site` відповідає на `/connect-app` 403 за будь-якого `Referer`: це блокер **B5** (таблиця в
  розділі 4), він діє на кожному хабі, з атестацією чи без. `/join` такої перевірки не має і працює.
- 302 через чужий сайт цей `Referer` зберігає. Тому `EXTRA_REFERRER` отримує лише вкладка App connect, яка відкриває
  `/connect-app` чи `/join` самого хаба (`CustomTabBrowser`, `namesApp`), а решта вкладок і посилань — ніколи. Якщо сам
  відкритий хаб переспрямує вкладку на інший хаб, `Referer` дійде й туди: від цього захищає перевірка `iss` у застосунку.
- Виправлення B5 (`fh:internal/web/web.go`, `connectAppGate`, `bac9d7e`) діє лише на хабі з Android-застосунком: потрібні
  `android:<applicationId>` у `FH_APP_BUNDLES` і `FH_APP_ANDROID_CERT_DIGESTS` (`fh:internal/core/android.go`,
  `AndroidApp.On`). Для debug-збірки це `android:com.devxpro.familyhub.debug` і відбиток debug-підпису. Кожна платформа в
  `FH_APP_BUNDLES` буває один раз, тож debug-збірка потребує окремого тестового хаба.
- З відбитками discovery каже `android_key_attestation: true`, і обмін вимагає атестації, а `FH_APP_ATTEST_APP_IDS=none` хаб
  тоді не приймає. Атестацію застосунок робить з T9.3. На хабі з `none` `/connect-app` у Chrome лишається 403 і у v1.23.0.
- Chrome передає `familyhub://connect` застосунку, який відкрив вкладку, і через 8 с після останнього дотику.

**Заміряно з атестацією** (T9.3, 27.12.2026): хаб v1.23.0, debug-збірка, той самий емулятор і Chrome.
- `/connect-app` у Custom Tab відкривається, згода повертає код, обмін з `android-key` хаб відхиляє: `check=chain`, бо
  ключ емулятора програмний. Застосунок каже підключитися за посиланням, і device link на тому ж хабі працює.
- Ланцюжок Keystore емулятора код gatekeeper з його власним коренем проводить через усі перевірки до `security_level`:
  порядок, кодування й challenge правильні, пакет і відбиток підпису в ньому — застосунку.

Повний вхід на справжньому телефоні й другий браузер перевіряє T9.2.

### B4. Посилання на Google Play

Це лише косметика:
- `FH_APP_STORE_URL` приймає тільки `apps.apple.com` (`fh:internal/core/applinks.go:126-139`);
- веб на Android ховає кнопки додатка (`gk:ui/src/features/account/ConnectApp.tsx:24`, `gk:ui/src/lib/platform.ts:21-31`).

Нічого не робимо.

---

## 5. Рішення для Єгора: деталі

**D1. `applicationId`.**
- Його не можна змінити після публікації. Від нього залежать `FH_APP_BUNDLES` (B1), відбиток підпису для Key
  Attestation (B3) і назва в Play.
- Рішення власника 27.12.2026: `com.devxpro.familyhub`, той самий, що bundle id iPhone-застосунку; debug-збірки —
  `com.devxpro.familyhub.debug`.

**D2. Play і Firebase.**
- Play Console з першого етапу: внутрішнє тестування дає зручну доставку на телефони.
- Firebase додаємо лише на етапі 7, коли відомо, хто тримає relay.
- З T7.3 (грудень 2026) у застосунку є Firebase Cloud Messaging і нічого більше з Firebase. Телефон без Google Play services
  працює без пушів.
- Сканер QR — декодер ZXing усередині застосунку, Play services не потрібні. До 29.12.2026 був ML Kit bundled; замінили,
  бо він передавав телеметрію службі Play services (https://developers.google.com/ml-kit/android-data-disclosure).

**D3. Wear OS.**
- Сповіщення телефона дзеркаляться на годинник без коду
  (https://developer.android.com/training/wearables/notifications/bridger).
- Ongoing-сповіщення дзвінків не дзеркаляться, але Core-Telecom дає відповісти з годинника
  (https://developer.android.com/develop/connectivity/telecom/voip-app/telecom).
- Окремий Wear-додаток можна розглянути, коли буде B1.

**D4. Вигляд.**
- Material 3 1.5.0.
- Кольори з `ios/README.md:777-785`: Accent `#0066CC`/`#0A84FF` та інші. Динамічного кольору немає: бренд
  лишається.
- Іконки модулів беремо з колонки lucide в `fh:docs/snippets/tab-icons.json`.
- Тексти й структура екранів 1:1 з `ios/design/IA.md`.

**D5. minSdk 30.** Частки пристроїв за даними Android Studio
(https://dl.google.com/android/studio/metadata/distributions.json, Last-Modified 2026-10-29), рахуючи від
вказаного рівня й вище:

| minSdk | Частка |
|---|---|
| 28+ | 97,0 % |
| 30+ | 88,2 % |
| 31+ | 77,7 % |
| 33+ | 68,1 % |

Чому саме 30:
- API 30 дає `setUserAuthenticationParameters(0, BIOMETRIC_STRONG | DEVICE_CREDENTIAL)` і device credential разом
  із `CryptoObject` (https://developer.android.com/identity/sign-in/biometric-auth). Це точний аналог iOS
  `.deviceOwnerAuthentication` перед кожним підписом.
- ECDH у Keystore (`PURPOSE_AGREE_KEY`) з'являється лише з API 31
  (https://developer.android.com/reference/android/security/keystore/KeyProperties#PURPOSE_AGREE_KEY).
  Тому ключі пристрою (етап 8) вмикаються лише на 31+, як iOS вимикає їх без Secure Enclave.

**D6. Ключі входу не синхронізуються.**
- Платформні passkeys Google Password Manager нам недоступні: в іншого origin немає підтримки на сервері (розділ 3).
- Програмний ключ у Block Store послабив би захист.
- Тому чесно: один телефон — один ключ. «Ваші хаби» на O1 показує хаби з ключами цього телефона.

---

## 6. Архітектура

### 6.1 Стек і версії

Версії звірено з офіційними джерелами 2026-12-12.

| Що | Версія | Джерело |
|---|---|---|
| Kotlin | 2.5.0 (2026-12-02) | https://kotlinlang.org/docs/releases.html |
| AGP | 9.5.3; потребує Gradle 9.6.0 і JDK 17; підтримує до API 37 | https://developer.android.com/build/releases/agp-9-5-0-release-notes |
| compileSdk | 37.1: Compose BOM 2026.12.00 вимагає ≥ 37.1 | https://developer.android.com/develop/ui/compose/bom/bom-mapping |
| targetSdk | 36. Play з 2026-08-31 вимагає API 36 для нових додатків і оновлень. Наступний поріг, API 37 у серпні 2027, згадано лише в блозі; на сторінці вимог його ще немає (не підтверджено) | https://developer.android.com/google/play/requirements/target-sdk |
| minSdk | 30 (D5) | — |
| Compose BOM | 2026.12.00: material3 1.5.0, ui 1.13.1 | https://developer.android.com/develop/ui/compose/bom/bom-mapping |
| Navigation 3 | 1.2.2 (stable) | https://developer.android.com/jetpack/androidx/releases/navigation3 |
| Lifecycle | 2.11.1 | https://developer.android.com/jetpack/androidx/releases/lifecycle |
| kotlinx.coroutines, kotlinx.serialization | 1.11.0, 1.13.0 | GitHub releases Kotlin/* |
| OkHttp | 5.5.1 | https://repo1.maven.org/maven2/com/squareup/okhttp3/okhttp/ |
| androidx.biometric (+ `biometric-compose`) | 1.4.0 (2026-12-02) | https://developer.android.com/jetpack/androidx/releases/biometric |
| CameraX, ZXing core | 1.7.0, 3.5.4 | https://developer.android.com/jetpack/androidx/releases/camera; https://github.com/zxing/zxing |
| DataStore | 1.3.0 | https://developer.android.com/jetpack/androidx/releases/datastore |
| AppCompat (мова додатка до API 33) | 1.8.0 | https://developer.android.com/guide/topics/resources/app-languages |
| Tink (лише HPKE для конвертів, етап 8) | `tink-android` 1.24.0 | https://github.com/tink-crypto/tink-java/releases/tag/v1.24.0 |
| Core-Telecom (етап 7) | 1.1.0 (2026-11-04) | https://developer.android.com/jetpack/androidx/releases/core |
| Firebase BoM (етап 7) | 35.3.0, messaging 26.0.3 | https://firebase.google.com/support/release-notes/android |
| Тести | JUnit, Robolectric 4.18.1, Roborazzi 1.81.0, Compose UI test, OkHttp MockWebServer | GitHub releases |

**Свідомо не беремо:**
- `androidx.security:security-crypto`: застарів, «in favour of … direct use of Android Keystore»
  (https://developer.android.com/jetpack/androidx/releases/security).
- Credential Manager: див. D6.
- Hilt: досить ручного DI через `AppEnvironment` (live чи fake), як на iOS (`ios/FamilyHub/Model/AppEnvironment.swift`).
- Ktor: OkHttp простіший для «без cookie, без кешу, без редиректів».
- Room: даних мало, вистачає файлів і DataStore.

**Вимоги Play на майбутнє (етап 7):**
- FGS `phoneCall` потребує `MANAGE_OWN_CALLS` і декларації в Play Console з відео
  (https://developer.android.com/develop/background-work/services/fgs/service-types,
  https://support.google.com/googleplay/android-developer/answer/13392821).
- `USE_FULL_SCREEN_INTENT` дається за замовчуванням лише додаткам, для яких дзвінки — основна функція; інакше
  користувач вмикає вручну, а `canUseFullScreenIntent()` є з API 34
  (https://developer.android.com/reference/android/app/NotificationManager#canUseFullScreenIntent()).
- Аналога iOS critical alerts немає: найближче — `IMPORTANCE_HIGH`, `CATEGORY_CALL` і обхід DND, якщо його дозволив
  користувач.

### 6.2 Модулі Gradle

```
:app              Compose-екрани, навігація, AppEnvironment (live/fake), ресурси
:hubkit           чистий Kotlin/JVM: клієнт, моделі, discovery, посилання, origin, помилки,
                  wire WebAuthn, sealed, confirm-формат, push-формат, snapshot-модель
:hubkit-android   Keystore, BiometricPrompt, сховища, мережа (ConnectivityManager)
:fakehub          FakeHub : HubApi (+ сид-сценарії) — для демо (release теж), debug-збірки, превʼю і тестів
:vectors          лише тести: читає копії векторів, порівнює з Kotlin-виходом
```

`:hubkit` не залежить від Android, тож його тести швидкі й не потребують емулятора. Платформну криптографію ховаємо
за інтерфейсами `KeyProvider` і `UserVerifier`, як у Swift (`ios/HubKit/Sources/HubKit/Auth/AppKeyStore.swift`,
`UserVerifier.swift`).

### 6.3 Мови й ресурси

- Скрипт `tools/xcstrings2android` (Python) у новому репозиторії бере `.xcstrings` з еталона і пише
  `res/values-*/strings.xml`:
  - ключі: `.` стає `_`;
  - `%@` стає `%s`, `%lld` стає `%d`, позиційні аргументи зберігаються;
  - `variations.plural` стає `<plurals>`;
  - коментар перекладача переноситься в XML-коментар.
- Папки мов: `values-pt-rBR`, `values-b+zh+Hans`, `values-b+zh+Hant`, `values-ar`.
- Мову обирає сам додаток: `generateLocaleConfig = true` і AppCompat
  (https://developer.android.com/guide/topics/resources/app-languages).
- Рядки під iOS (~65) замінюємо Android-варіантами під тими самими іменами ресурсів (`tools/android-wording.json`) і
  перекладаємо 13 мовами.
- Тест перевіряє повноту, плейсхолдери й CLDR-категорії, як `LocalizationTests`.

### 6.4 HubKit → Kotlin

Пакети — в `:hubkit`, якщо не вказано інше.

| HubKit | Розмір | Kotlin | Платформне |
|---|---|---|---|
| Client: `HubAPI`, `HubClient`, `HubTransport`, `HubError`, `HubOrigin`, `ClientIdentity`, `SessionStore`, `SavedHubs` | 1 913 | `HubApi` (suspend), `HubClient` на OkHttp | Заголовки: `Accept: application/json`; `User-Agent: FamilyHub/<v> (<модель>; Android <v>)` з тим самим чищенням, що `ClientIdentity.swift:57-66`; `<csrf_header>: 1` з discovery; `Authorization: Session …`; **жодного `Origin`** (`HubClient.swift:6,97-143`). Без cookie, кешу й редиректів (`HubTransport.swift:13-23,66-71`). Помилка `401 no_session` скидає токен |
| Models | 1 787 | `@Serializable` з явними `@SerialName`; списки `null` читаються як порожні (`HubClient.swift:169-172`) | — |
| Discovery | 271 | 1:1 | — |
| Links: `HubLink`, `LinkHost` | 295 | 1:1 побайтово | — |
| Auth: `AppAuthenticator`, `WebAuthnWire`, `AppConnect` | 1 299 | `WebAuthnWire` 1:1 (`clientDataJSON` збираємо вручну; 164 і 37 байтів authData; COSE 77 байтів; attestationObject 194 байти; JSON із сортованими ключами й `/` без екранування) | `:hubkit-android`: `KeystoreAppKeyStore` (6.5) |
| Attest | 129 | `AppAttest`: той самий хеш; замість App Attest — Android Key Attestation (T9.3) | `KeystoreAppAttester` |
| Sealed: OAEP, DER, SealingKey | 357 | 1:1: власний EME-OAEP поверх `RSA/ECB/NoPadding` | — |
| Confirm: формат, крипто, рушій, ключі пристрою, піни отримувачів | 1 871 | формат і рушій 1:1 | ключі в Keystore; HPKE описано в 6.6 |
| Push: payload, ключі, публічний клієнт, seen | 1 621 | формат і `PublicNotifyClient` 1:1 (корисні вже для FakeHub і тестів) | `WatchLink` не переносимо |
| Icons: PNG-перевірка, кеш, палітра | 275 | 1:1 (`CRC32`, `BitmapFactory`; FNV-1a над UTF-16 збігається) | `cacheDir` |
| Snapshot | 372 | 1:1 (HMAC-імена файлів) | AES-GCM у `noBackupFilesDir`; ключ HMAC для імен — у Keystore (6.5) |
| Tabs: вкладки, форми, піни sealed-форм | 820 | 1:1; іконки lucide; підказки автозаповнення за `fh:docs/snippets/autocomplete.json` | — |
| Fakes | 3 668 | `:fakehub` (6.7) | — |

### 6.5 Ключі: Keystore і BiometricPrompt

| Ключ | iOS | Android |
|---|---|---|
| **Ключ входу** (автентифікатор), один на (RP ID, user handle) | програмний P-256 у iCloud Keychain з `WhenUnlocked`; Face ID або код-пароль перед кожним підписом (`KeychainAppKeyStore.swift:14-20`; `UserVerifier.swift:14-31`) | P-256 у AndroidKeyStore, `PURPOSE_SIGN`, `DIGEST_SHA256`, `setUserAuthenticationRequired(true)`, `setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG or AUTH_DEVICE_CREDENTIAL)`. Підпис робиться через `BiometricPrompt` з `CryptoObject(Signature)`. StrongBox — якщо є (`FEATURE_STRONGBOX_KEYSTORE`); інакше TEE. **Реєстрація приватного ключа не вимагає**: `fmt: none` не має підпису. Тому UV при реєстрації чесно підтверджуємо окремим BiometricPrompt без `CryptoObject`. `SHA256withECDSA` віддає DER, а go-webauthn вимагає мінімальний DER (`gk:docs/NATIVE.md`, «Assertion»); перевіряємо вектором |
| **sign** (ключ пристрою) | Secure Enclave, `biometryCurrentSet` (`DeviceKeys.swift:208-217`) | Keystore P-256, `AUTH_BIOMETRIC_STRONG`, тайм-аут 0, `setInvalidatedByBiometricEnrollment(true)`. Підпис перекодовуємо з DER у сирі r‖s (64 байти) |
| **agree** (ключ пристрою) | Secure Enclave, той самий Face ID | Keystore `PURPOSE_AGREE_KEY` (API 31+), `AUTH_BIOMETRIC_STRONG` з **коротким тайм-аутом** (кілька секунд): `CryptoObject(KeyAgreement)` працює лише з Android 16 QPR2 (https://developer.android.com/reference/androidx/biometric/BiometricPrompt.CryptoObject). Отже, як і на iOS, один BiometricPrompt (через sign) відмикає обидва ключі, але `sign` дає на нього один підпис. Про втрату після нової біометрії каже лише `sign` (`KeystoreDeviceKeys.isLost`) |
| **bundle** (ключ пристрою) | Secure Enclave без біометрії | Keystore P-256 без автентифікації |
| Сесія, seal-ключ пушу, вміст знімка | сесія й seal-ключ: Keychain `ThisDeviceOnly`; знімок: файл із `FileProtectionType.complete` | AES-256-GCM-ключ Keystore шифрує файли в `noBackupFilesDir`. Для сесії й знімка `setUnlockedDeviceRequired(true)` лише на Android 11 (API 30) і від Android 15 (API 35); на Android 12–14 (API 31–34) без нього, бо там Keystore розуміє «розблоковано» не так, як екран блокування, і робочий ключ виглядав би зламаним (`KeystoreSessionKey.requiresUnlockedDevice`). Для seal-ключа ні на жодній версії, бо FCM-сервіс мусить читати його на заблокованому екрані |
| Імена файлів знімка | HMAC-SHA256 з випадковою сіллю встановлення, сіль у Keychain (`SnapshotSalt`) | HMAC-SHA256 з неекспортованим ключем Keystore `fh.snapshot.names.v1` (`KeystoreSnapshotNames`); файлу із сіллю немає. Розблокування ключ не вимагає: ім'я потрібне, щоб стерти файл і на заблокованому пристрої. **Рішення користувача, 15.12.2026** |

Бекап вимкнено: `allowBackup=false` плюс `dataExtractionRules`, які виключають усе. Ключі Keystore однаково не
переживають бекап.

### 6.6 Криптографія: алгоритми й наявність на Android

| Що | Точно | Де в еталоні | Android |
|---|---|---|---|
| WebAuthn-підпис | ECDSA P-256 / SHA-256 над `authData ‖ SHA-256(clientDataJSON)`, DER | `ios/HubKit/Sources/HubKit/Auth/WebAuthnWire.swift:171-258`; `gk:docs/NATIVE.md`, «The app authenticator» | Keystore `SHA256withECDSA` |
| Sealed-поле | RSAES-OAEP, SHA-256, **MGF1-SHA-256**, label `fh-sealed/v1\|module\|acc\|person\|field\|kid` (і `fh-sealed-form/v1\|…\|form\|field\|kid`); RSA-3072; `sealed.v1.<kid>.<b64u>` | `fh:pkg/contract/sealed/sealed.go:31-32,75-87,156`; `ios/HubKit/Sources/HubKit/Sealed/OAEP.swift:3-46` | Власний EME-OAEP над `RSA/ECB/NoPadding` (так дає перевірку known-answer з фіксованим seed), або JCA `RSA/ECB/OAEPPadding` з явним `OAEPParameterSpec(SHA-256, MGF1, SHA256, PSpecified(label))`. Застереження: рядок `OAEPWithSHA-256AndMGF1Padding` в AndroidKeyStore бере MGF1-SHA-1 (https://developer.android.com/privacy-and-security/cryptography) |
| Пуш-пейлоад | ChaCha20-Poly1305, ключ 32 Б, nonce 12 Б, AAD `fhpush1\|<bundle>\|<device>`, паддинг нулями до 256, `s` у стандартному base64 | `fh:internal/notify/seal.go:10-63`; `ios/HubKit/Sources/HubKit/Push/PushPayload.swift:260-319` | `ChaCha20/Poly1305/NoPadding`, API 28+ (https://developer.android.com/reference/javax/crypto/Cipher) |
| Формат підтверджень | P-256; ключі X9.63 (65 Б), b64u; підпис **сирий r‖s**; `kid` = b64u(SHA-256[0..16]); Tuple із довжинами u32 BE; 8 міток `fh-*/v1` | `fh:pkg/contract/confirm/confirm.go:48-72,98-165`; `ios/HubKit/Sources/HubKit/Confirm/ConfirmFormat.swift:30-155` | платформа: EC, SHA-256; конвертація DER ↔ r‖s |
| Бандл і конверт | HPKE RFC 9180 base: DHKEM(P-256, HKDF-SHA256) `0x0010`, HKDF-SHA256 `0x0001`, AES-256-GCM `0x0002`, AAD порожній; `dsealed.v2.…`, `fhenv.v1.…` | `fh:pkg/contract/confirm/dsealed.go:44-55,159-187`; `fh:pkg/contract/confirm/envelope.go:50-109` | **Запечатати** (конверт, програмний ключ отримувача) — Tink HPKE. **Відкрити** бандл ключем agree з Keystore Tink не вміє: власний DHKEM-decap (ECDH Keystore, далі HKDF і AES-GCM; ~150 рядків), перевірка вектором. Платформний `android.crypto.hpke` з'явився лише в API 37 (https://developer.android.com/reference/android/crypto/hpke/package-summary) |
| PKCE (етап 9) | verifier 32 Б, challenge = b64u(SHA-256), state 16 Б | `ios/HubKit/Sources/HubKit/Auth/AppConnect.swift:41-60` | платформа |
| Знімок, «вже бачили» | HMAC-SHA256, SHA-256 | `SnapshotStore.swift:233-239`; `PushSeen.swift:30` | платформа; ключ HMAC знімка — у Keystore (6.5) |

### 6.7 FakeHub

`ios/HubKit/Sources/HubKit/Fakes/*` має 5 350 рядків (у v1.11.0 було 3 668). Це хаб у пам'яті з:
- сесіями, step-up і одноразовими посиланнями;
- App connect і задачами деплою;
- пушами, запечатаними справжнім ключем;
- підтвердженнями, вкладками й формами;
- сценаріями `default`, `member`, `signed-out`, `fresh`, `trouble` та іншими (`FakeHubSeed.swift`; вони збігаються з
  веб-моками `fh:web/src/mocks`);
- перемикачами offline, unreachable, pushOff, confirm та іншими (`FakeHub.swift:12-74`).

У Kotlin:
- `:fakehub` реалізує той самий `HubApi`; до кожного екрана додаємо потрібну частину.
- Debug-збірка вмикає його через extras запуску, аналоги `-fakeHub`, `-fakeLink`, `-fakeState`, `-screen`
  (`ios/FamilyHub/App/DebugLaunch.swift:6-227`), наприклад:
  `adb shell am start -n <id>/.MainActivity --es fakeHub default`.
- Release-збірка extras ігнорує; `:fakehub` входить до неї лише заради демо з екрана привітання.
- Мережевий рівень тестуємо OkHttp `MockWebServer`, як `ios/HubKit/Tests/HubKitTests/Client/StubURLProtocol.swift`.

### 6.8 Тест-вектори

Копіюємо їх у новий репозиторій у `vectors/` з файлом `SOURCES.md`: шлях, тег, SHA-256. Тест падає, якщо копія
відрізняється від зафіксованого хеша.

| Вектор | Що фіксує | Звідки |
|---|---|---|
| `gk:auth/testdata/app-authenticator.json` (копія в `ios/HubKit/Tests/Fixtures/`; я перевірив, що вона ідентична) | реєстрація й вхід автентифікатора, побайтово, крім підпису | gatekeeper v0.12.1; від v0.9.0 файл не змінювався |
| `fh:docs/snippets/push-vector.json` | ChaCha20-Poly1305: 3 випадки й 4 відмови | `fh:internal/notify/seal_test.go:41-88` |
| `fh:docs/snippets/confirm-vector.json` | ключі, Tuple, доказ, бандл, конверт, рішення, відмови | `fh:pkg/contract/confirm/vector_test.go` |
| `fh:pkg/contract/confirm/testdata/trust-vector.json`, `swift_trust_vector.json` | хеш запиту на пару (`trust`) і підписане схвалення | `fh:pkg/contract/confirm/trust_test.go` |
| `fh:docs/snippets/sealed-form-vector.json`, `fh:pkg/contract/sealed/testdata/test-key.json`, `webcrypto-vector.json` | sealed-поля | `fh:pkg/contract/sealed/form_test.go`, `webcrypto_test.go` |
| `ios/HubKit/Tests/HubKitTests/Sealed/Fixtures/oaep-known-answers.json` | EME-OAEP з фіксованим seed | (Go-програма, одноразова) |
| `fh:docs/snippets/tab-icons.json`, `autocomplete.json` | іконки, підказки автозаповнення | `fh:pkg/contract/tab_test.go`, `form_test.go` |

**Зворотна перевірка** (Kotlin → Go) іде без змін у чужих репозиторіях. CI нового репозиторію клонує теги в
тимчасову теку й запускає:
- `GK_APP_AUTH_VECTOR=<наш файл> go test ./auth -run TestAppAuthenticatorVector` у gatekeeper
  (`gk:docs/NATIVE.md`, «The test vector»);
- `go test ./pkg/contract/sealed -run TestSwiftVector` і `./pkg/contract/confirm -run TestSwiftVector` у family-hub,
  підклавши наш файл замість `testdata/swift-vector.json`. Тести читають саме цей шлях:
  `fh:pkg/contract/sealed/swift_test.go:17`, `fh:pkg/contract/confirm/swift_test.go:41`;
- `go test ./pkg/contract/confirm -run TestSwiftTrustVector` у family-hub, підклавши наш файл замість
  `testdata/swift_trust_vector.json`.

---

## 7. Етапи детально

Кожен етап закінчується тим, що можна запустити й побачити. Етапи 0–6 не залежать від жодного блокера. Картки
лежать у [TASKS.md](TASKS.md).

0. **Каркас і FakeHub (28 год).**
   - Gradle-проєкт, тема M3 і токени кольору, Navigation 3, `AppEnvironment` (live чи fake).
   - Ядро `:fakehub` зі сценаріями.
   - CI (збірка, unit-тести, lint).
   - *Видно:* `--es fakeHub default` відкриває оболонку з вкладками.
1. **Вхід у справжній хаб (62 год).**
   - Origin, посилання, discovery, `HubClient`, моделі.
   - `WebAuthnWire` і `KeystoreAppKeyStore`.
   - Онбординг O1–O7 і сканер.
   - `HubCaller` (step-up, повторний вхід).
   - Сховище сесії.
   - Вектори: автентифікатор і зворотна перевірка в CI.
   - *Видно:* на справжньому хабі v1.16.0 сканую QR device link і після відбитка бачу «Сім'я» зі своїм ім'ям.
2. **Сім'я, хаби, офлайн (46 год).**
   - F1–F13, S1, кілька хабів, банер зв'язку, знімок.
   - *Видно:* усе з вкладки Сім'я; режим польоту показує банер і дані зі знімка.
3. **Сервіси й вкладки модулів (52 год).**
   - C1–C4, вкладки, форми, sealed-налаштування (OAEP і вектори), іконки.
   - *Видно:* налаштовую модуль із секретним полем; бачу вкладку модуля й роблю свайп-дію.
4. **Адмінка (36 год).**
   - A1–A13, деплой і задачі.
   - *Видно:* суперадмін ставить модуль і дивиться журнал задачі.
5. **Підтвердження без пушу (16 год).**
   - Банер, аркуш `requires: any`, відхилення.
   - Пояснення для `device`.
   - *Видно:* FakeHub і справжній хаб показують банер; схвалюю після відбитка.
6. **Мови, доступність, реліз (32 год).**
   - Конвертер `.xcstrings`, 13 мов, RTL, TalkBack, масштаб шрифту.
   - Підпис, AAB, внутрішнє тестування Play.
   - *Видно:* додаток арабською, з Play internal track.
7. **Пуші й дзвінки (58 год, B1).**
   - FCM, розшифрування, канали, перемикачі.
   - Core-Telecom з CallStyle і FGS `phoneCall`, озвучення, декларації Play.
   - *Видно:* тестовий дзвінок на заблокованому телефоні.
8. **Ключі пристрою (42 год, B2).**
   - Ключі sign, agree й bundle.
   - Рушій підтверджень, HPKE, піни, device-форми.
   - *Видно:* підтвердження Vault із кодом і довірою отримувачу.
9. **App connect (16 год, B3 або хаб з `none`).**
   - Custom Tab, `familyhub://connect`, PKCE, перевірка `iss`.
   - Атестація Android (T9.3).
   - *Видно:* «Увійти через сайт хаба».

---

## 8. Що не перевірено

- App connect на справжньому телефоні, разом із прийнятою хабом атестацією, і у другому браузері (T9.2); на емуляторі з
  Chrome перевірено, див. B3 і B5.
- Чи завжди Keystore `SHA256withECDSA` дає мінімальний DER на всіх пристроях. Ловимо вектором і зворотною
  перевіркою на реальному телефоні.
- Чи відкриває `ACTION_VIEW` на `claude.ai/customize/connectors…` застосунок Claude на Android.
- Чи приймає Conscrypt `PSource.PSpecified` для OAEP. Не критично: план — власний EME-OAEP.
- Чи генерує Tink 1.24.0 HPKE з P-256/AES-256-GCM у форматі `enc ‖ ct`, побайтово сумісному з Go `crypto/hpke`.
  Перевіримо `confirm-vector.json` на етапі 8.
- Час генерації ключів у StrongBox і поведінка на телефонах без нього (fallback на TEE).
- Рядки екранів Сім'ї, Сервісів, Адмінки й Підтверджень (розділ 2.2) я звірив вибірково, не кожен.
- Дата наступної вимоги Play (API 37) офіційно не опублікована.
