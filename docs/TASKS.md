# Family Hub для Android: картки для Paseo Dash

Картки впорядковані. Усі виконуються в репозиторії **ergoTech/family_hub-android** (trunk `main`).

**Еталон.** Обидва репозиторії публічні, лише для читання. Клонуйте їх у тимчасову теку на тегах і нічого туди не
пушіть:
- `fh:` — devXpro/family-hub **v1.22.0** (`56c8df2`): `git clone --depth 1 --branch v1.22.0 https://github.com/devXpro/family-hub`.
- `gk:` — devXpro/mcp-gatekeeper **v0.12.1** (`ea77424`): `git clone --depth 1 --branch v0.12.1 https://github.com/devXpro/mcp-gatekeeper`.

Картки E0–E9 писали за v1.11.0 (`bc9d1e6`) і v0.9.0 (`7bf8229`), частину доповнено за v1.16.0; версії й номери рядків у
них не змінено. Що змінилося відтоді: [android/etalon-v1.16.0.md](android/etalon-v1.16.0.md),
[android/etalon-v1.17.1.md](android/etalon-v1.17.1.md), [android/etalon-v1.22.0.md](android/etalon-v1.22.0.md).

**Стан на 2026-12-28.** Етапи E0–E6 змерджено, як і картки E7–E8 з позначкою «можна до виправлень сервера», T8.3 і ці PR:

| PR | Що | Картка |
|---|---|---|
| [#127](https://github.com/ergoTech/family_hub-android/pull/127) | Три нестабільні тести | — |
| [#128](https://github.com/ergoTech/family_hub-android/pull/128) | Еталон v1.17.1 і gatekeeper v0.11.0, цей план | ERG-G05V3, [#99](https://github.com/ergoTech/family_hub-android/issues/99) |
| [#130](https://github.com/ergoTech/family_hub-android/pull/130) | «Delete my account» | [#103](https://github.com/ergoTech/family_hub-android/issues/103) |
| [#131](https://github.com/ergoTech/family_hub-android/pull/131) | «All in one» | T10.1 |
| [#129](https://github.com/ergoTech/family_hub-android/pull/129) | Вкладки модулів за контрактом v1.17.1 | T10.2 |
| [#132](https://github.com/ergoTech/family_hub-android/pull/132) | «Про застосунок» | [#107](https://github.com/ergoTech/family_hub-android/issues/107), без двох адрес |
| [#133](https://github.com/ergoTech/family_hub-android/pull/133) | Дрібні виправлення, безпечніше видалення | — |
| [#134](https://github.com/ergoTech/family_hub-android/pull/134) | Англійські дані фейкового хаба | T10.3 |
| [#145](https://github.com/ergoTech/family_hub-android/pull/145) | Живий екран модуля | T10.5 |
| [#146](https://github.com/ergoTech/family_hub-android/pull/146) | FCM і реєстрація телефона | T7.3; пуш через Google на телефоні ще перевіряємо |

Лишилося:

| Що | Картки | Чого чекає |
|---|---|---|
| Можна робити зараз | T7.6, T10.9, T9.2 (телефон і другий браузер) | для T7.6 relay з ключем Firebase уже є, тимчасовий: працює на Mac власника |
| Чекає на справжній телефон | T7.3: пуш через Google | relay є, тестовий хаб v1.23.0 каже `"fcm": true`; перша перевірка — з власником |
| Чекає на справжній телефон | T9.3: хаб приймає атестацію | сервер готовий з v1.23.0 (B3, B5); кроки — у картці T9.3 |
| Лише власник | оплата GitHub Actions, дві адреси для #107, ключ підпису, Play Console | — |

**Що спершу прочитати агентові.**
- `AGENTS.md` у корені репозиторію.
- [PLAN.md](PLAN.md): розділи 6 (архітектура) і 4 (блокери).
- Специфікацію екранів `fh:ios/design/IA.md` за ID екрана (O1, F5, A10…).

**Правила для всіх карток.**
- Поведінку й тексти беремо з iOS-коду еталона, з вказаних у картці файлів.
- На Android додаток погашає посилання напряму і **ніколи** не реєструється як `ios` (PLAN, розділ 4).
- Кожна картка закінчується зеленим `./gradlew check` і PR у `main`.

**Етапи.** Оцінка — години роботи агента.

| Етап | Год | Блокер |
|---|---|---|
| E0 | 28 | — |
| E1 | 62 | — |
| E2 | 46 | — |
| E3 | 52 | — |
| E4 | 36 | — |
| E5 | 16 | — |
| E6 | 32 | — |
| E7 | 58 | B1 |
| E8 | 42 | B2 |
| E9 | 16 | B3 |
| E10 | не оцінено | — |

Картки з позначкою «можна до виправлень сервера» в E7–E9 не залежать від блокера.

**Залежність E7–E9 (рішення користувача 12.12.2026).** Листа власнику не шлемо: блокери B1–B3 виправляємо самі в
коді devXpro/family-hub і devXpro/mcp-gatekeeper (окремі задачі в окремих клонах, поза годинами цих карток) і подаємо
туди PR. Решта карток E7–E9 завершені лише коли: PR прийнято, вийшов реліз хаба чи gatekeeper, користувач оновив хаб,
а для E7 ще й працює relay з Firebase-акаунтом. Етапи E0–E6 від цього не залежать.

---

## E0. Каркас і FakeHub

### T0.1 Каркас Gradle-проєкту
- **Бриф.**
  - Створи модулі `:app`, `:hubkit` (чистий Kotlin/JVM), `:hubkit-android`, `:fakehub`, `:vectors`, з version
    catalog. Версії: Kotlin 2.5.0, AGP 9.5.3 (Gradle 9.6.0, JDK 17), Compose BOM 2026.12.00, Navigation 3 1.2.2,
    OkHttp 5.5.1, kotlinx.serialization 1.13.0, coroutines 1.11.0.
  - SDK: `minSdk 30`, `targetSdk 36`, `compileSdk 37.1` (Compose BOM 2026.12.00 вимагає ≥ 37.1).
  - `applicationId` бери з `gradle.properties` (`fh.applicationId`); debug-збірка має суфікс `.debug`.
  - У маніфесті: `allowBackup=false`; `dataExtractionRules` виключають усе.
  - Release-збірка не залежить від `:fakehub`.
- **Критерії.**
  - `./gradlew assembleDebug assembleRelease test lint` зелений.
  - `apkanalyzer dex packages` для release-APK не містить пакета `fakehub`.
  - Debug-APK встановлюється на емулятор API 30 і API 36.
- **Залежності:** —. **Етап:** E0. **Оцінка:** 6 год.

### T0.2 CI
- **Бриф.**
  - GitHub Actions на `ubuntu-latest`. На PR і на `main`: `assembleDebug`, `test`, `lint`.
  - Кешуй Gradle.
  - Окремий job `reference`: клонує `fh:` v1.11.0 і `gk:` v0.9.0 у `$RUNNER_TEMP` і ставить Go за `fh:go.mod`. Його
    використають T1.4, T3.3, T8.1, T8.2.
- **Критерії.**
  - Перший прогін на `main` зелений.
  - Job `reference` виводить `git rev-parse --short HEAD` обох клонів: `bc9d1e6` і `7bf8229`.
- **Залежності:** T0.1. **Етап:** E0. **Оцінка:** 2 год.

### T0.3 Тема M3 і токени
- **Бриф.**
  - Material 3 зі світлою й темною схемами.
  - Кольори з `fh:ios/README.md:474-482` і `fh:ios/FamilyHub/Resources/Assets.xcassets/*.colorset`: Accent,
    AccentFill, Danger/Warning/SuccessText, LaunchBackground. Динамічного кольору немає.
  - Налаштування вигляду «Система / Світлий / Темний» зберігай у DataStore (аналог `@AppStorage`,
    `fh:ios/FamilyHub/UI/Family/AppearanceView.swift:31`).
- **Критерії.**
  - Roborazzi-знімки зразкового екрана у світлій і темній темах записані й перевіряються в CI.
  - Контраст тексту статусу ≥ 4.5:1 в обох темах; це перевіряє unit-тест над токенами.
- **Залежності:** T0.1. **Етап:** E0. **Оцінка:** 3 год.

### T0.4 Конвертер рядків `.xcstrings` → Android
- **Бриф.**
  - Скрипт `tools/xcstrings2android.py` бере `fh:ios/FamilyHub/Resources/*.xcstrings`, крім `Watch` і `InfoPlist`.
  - Перетворення:
    - ключ: `.` стає `_`;
    - `%@` стає `%s`, `%lld` стає `%d`; позиційні аргументи зберігаються;
    - `variations.plural` стає `<plurals>`;
    - коментар перекладача стає XML-коментарем.
  - Папки мов: `values` (en), `values-uk`, `-de`, `-pl`, `-es`, `-fr`, `-it`, `-pt-rBR`, `-nl`, `-tr`, `-ar`,
    `-b+zh+Hans`, `-b+zh+Hant`.
  - Згенеровані файли комітимо. Скрипт пише в шапку тег еталона.
  - Мову обирає сам додаток: `generateLocaleConfig = true` і AppCompat 1.8.0.
- **Критерії.**
  - Скрипт детермінований: повторний запуск не дає diff.
  - усі 837 ключів (857 без `Watch` 17 і `InfoPlist` 3) є в `values` і в усіх 13 мовах.
  - JVM-тест перевіряє: кожен ключ є в кожній мові; плейсхолдери збігаються з en; категорії plurals відповідають
    CLDR мови. Це аналог `fh:ios/FamilyHubTests/LocalizationTests.swift`.
- **Залежності:** T0.1. **Етап:** E0. **Оцінка:** 4 год.

### T0.5 Навігація й оболонка
- **Бриф.**
  - Navigation 3.
  - `AppRoot` з автоматом станів активного хаба: starting, connecting, problem, signedOut, ready
    (`fh:ios/FamilyHub/App/RootView.swift:64-102`).
  - `Shell` з `NavigationBar`: закріплені вкладки модулів, Сервіси, Сім'я, Адмін (лише суперадмін); бейджі
    (`fh:ios/FamilyHub/UI/Shell/ShellView.swift:6-88`).
  - `AppEnvironment` — інтерфейс із реалізаціями live і fake (`fh:ios/FamilyHub/Model/AppEnvironment.swift`,
    `FakeEnvironment.swift`). Корені вкладок поки заглушки.
- **Критерії.**
  - Compose UI-тест на fake-оточенні: член сім'ї бачить три вкладки, суперадмін — чотири.
  - Коли суперадмін втрачає роль, вибір вкладки переходить на Сервіси.
- **Залежності:** T0.3. **Етап:** E0. **Оцінка:** 5 год.

### T0.6 FakeHub: ядро й запуск із debug-extras
- **Бриф.**
  - У `:hubkit` інтерфейс `HubApi`; поки лише discovery, `me`, `account`, `passkeys`, `sessions`.
  - У `:fakehub` клас `FakeHub : HubApi`.
  - Сценарії `default`, `member`, `signed-out`, `fresh`, `trouble` перенеси з
    `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHubSeed.swift`.
  - Умови `offline` і `unreachable`: `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHub.swift:12-62`.
  - Debug-збірка читає extras `fakeHub`, `fakeState`, `screen`, `fakeLatency` (`fh:ios/FamilyHub/App/DebugLaunch.swift:6-145`).
- **Критерії.**
  - `adb shell am start -n <id>.debug/.MainActivity --es fakeHub default` відкриває оболонку з іменем Alice.
  - `--es fakeHub signed-out` відкриває екран O1.
  - `--es fakeState offline` показує проблему «немає мережі».
  - Unit-тести сценаріїв зелені.
- **Залежності:** T0.5. **Етап:** E0. **Оцінка:** 8 год.

---

## E1. Вхід у справжній хаб

### T1.1 Origin, посилання, адреса
- **Бриф.**
  - Побайтовий порт таких файлів:
    - `fh:ios/HubKit/Sources/HubKit/Client/HubOrigin.swift`;
    - `fh:ios/HubKit/Sources/HubKit/Links/HubLink.swift`;
    - `fh:ios/HubKit/Sources/HubKit/Links/LinkHost.swift`;
    - `fh:ios/FamilyHub/Model/HubAddress.swift`;
    - `fh:ios/FamilyHub/Model/LinkInput.swift`.
  - Для origin і посилань не використовуй `java.net.URI`: це байтова логіка.
  - Правила посилань: `gk:docs/NATIVE.md`, «One parser in the app».
- **Критерії.** Перенесено всі кейси з тестів еталона, і всі зелені:
  - `HubOriginTests`;
  - `HubLinkTests`;
  - `LinkHostTests`;
  - розбір адреси з `fh:ios/FamilyHubTests/AppConnectTests.swift`.
- **Залежності:** T0.1. **Етап:** E1. **Оцінка:** 6 год.

### T1.2 Discovery і вердикт
- **Бриф.**
  - Перенеси `fh:ios/HubKit/Sources/HubKit/Discovery/Discovery.swift`: поля, `api_level` і `native_level`, перевірку
    `rp_id` щодо `public_url`, вердикти «хаб застарий», «додаток застарий», «сюди не можна».
  - Поле `app_attest: true` означає для Android, що App Connect недоступний, якщо немає `android_key_attestation` (T9.3).
- **Критерії.**
  - Перенесено кейси `fh:ios/HubKit/Tests/HubKitTests/Discovery/DiscoveryTests.swift`.
  - Розбирається справжня відповідь хаба v1.11.0, записана у фікстуру.
- **Залежності:** T1.1. **Етап:** E1. **Оцінка:** 4 год.

### T1.3 HubClient, помилки, ідентичність клієнта
- **Бриф.**
  - OkHttp без cookie, кешу й редиректів.
  - Заголовки:
    - `Accept: application/json`;
    - `User-Agent: FamilyHub/<версія> (<Build.MODEL>; Android <RELEASE>)`, очищений за
      `fh:ios/HubKit/Sources/HubKit/Client/ClientIdentity.swift:34-66` і regex `gk:docs/NATIVE.md`, «Kind and label»;
    - `<csrf_header>: 1` на кожен запис;
    - `Authorization: Session <token>`;
    - **жодного `Origin` чи `Sec-Fetch-*`**.
  - Мапінг помилок: `fh:ios/HubKit/Sources/HubKit/Client/HubTransport.swift:47-62`. `401 no_session` скидає токен.
  - Моделі auth і `me` — kotlinx.serialization з явними іменами.
- **Критерії.**
  - Тести на MockWebServer, аналоги `fh:ios/HubKit/Tests/HubKitTests/Client/HubClientTests.swift`:
    - заголовки;
    - відмова від 3xx;
    - не-JSON відповідь означає `unreachable`;
    - `Retry-After`;
    - кодування сегментів шляху.
  - Мережевий крок discovery (`Discovery.fetch` у iOS) поверх готових `Discovery.read` і `Discovery.PATH` з T1.2,
    тести з `fh:ios/HubKit/Tests/HubKitTests/Discovery/DiscoveryTests.swift` (`theFetch`,
    `aFetchThatGetsNoAnswerThrows`, `checkAndAClientFromTheDocument`):
    - `GET /.well-known/family-hub`, без `Authorization`, з `User-Agent`;
    - `404` (JSON чи text/plain) означає `Missing`;
    - `2xx` не JSON або не документ означає `NotAHub`;
    - інший статус чи відсутність відповіді — `HubError` (`unreachable`, `offline`);
    - `HubClient` з документа бере `origin` і `csrf_header`.
  - User-Agent відповідає regex сервера для 20 різних `Build.MODEL`, зокрема з Unicode.
- **Залежності:** T1.2. **Етап:** E1. **Оцінка:** 10 год.

### T1.4 WebAuthnWire і вектор автентифікатора
- **Бриф.**
  - Чистий порт `fh:ios/HubKit/Sources/HubKit/Auth/WebAuthnWire.swift`:
    - `clientDataJSON` вручну;
    - authData на 164 і 37 байтів;
    - COSE на 77 байтів;
    - attestationObject на 194 байти;
    - credential JSON з відсортованими ключами й `/` без екранування.
  - AAGUID `ea9ba5e2-db21-4c93-aa9f-5bff64a5b17f`, поки користувач не вирішив інакше.
  - Скопіюй `gk:auth/testdata/app-authenticator.json` у `vectors/`; у `vectors/SOURCES.md` запиши шлях, тег і
    SHA-256.
  - Тест будує все з входів вектора і пише власний файл того ж формату зі своїм підписом.
- **Критерії.**
  - Усі поля, крім `signature`, побайтово збігаються з вектором.
  - Тест падає, якщо SHA-256 копії не збігається з записаним у `SOURCES.md`.
  - CI job `reference` запускає `GK_APP_AUTH_VECTOR=<наш файл> go test ./auth -run TestAppAuthenticatorVector` у
    клоні `gk:` v0.9.0, і той зелений.
- **Залежності:** T0.2, T1.3. **Етап:** E1. **Оцінка:** 8 год.

### T1.5 Ключ входу в Keystore і BiometricPrompt
- **Бриф.** Реалізуй `KeystoreAppKeyStore` і `UserVerifier` у `:hubkit-android` (PLAN 6.5).
  - Ключ: P-256 з `PURPOSE_SIGN`, `setUserAuthenticationParameters(0, AUTH_BIOMETRIC_STRONG or AUTH_DEVICE_CREDENTIAL)`.
    StrongBox, якщо є; інакше TEE.
  - Запис ключа: credential id, RP ID, origin, user handle, `pending` (`fh:ios/HubKit/Sources/HubKit/Auth/KeychainAppKeyStore.swift:8-20`).
  - Підпис через `BiometricPrompt` з `CryptoObject(Signature)`.
  - Реєстрація: окремий BiometricPrompt без `CryptoObject`.
  - Стани pending, commit і discard: `fh:ios/FamilyHub/Model/SignInCoordinator.swift:9-11,57-75`.
  - Для тестів є програмна реалізація; Robolectric Keystore не має.
  - Додаток бере знайомі хаби для O1 з цього сховища.
- **Критерії.**
  - Instrumented-тест на емуляторі API 30 і API 36: створення ключа, підпис через тестовий BiometricPrompt,
    commit, discard.
  - Unit-тест: підпис програмним ключем проходить перевірку вектором T1.4.
  - Якщо прибрати блокування екрана, ключ стає недійсним; додаток показує «ключ втрачено», а не падає.
- **Залежності:** T1.4. **Етап:** E1. **Оцінка:** 10 год.

### T1.6 Сховище сесій і збережених хабів
- **Бриф.**
  - `StoredSession` (origin, person, session id, token, expires) зберігай файлом у `noBackupFilesDir`, зашифрованим
    AES-256-GCM-ключем Keystore з `setUnlockedDeviceRequired(true)` (крім Android 12–14, див. PLAN, 6.5).
  - `SavedHubs` зберігай у DataStore (`fh:ios/HubKit/Sources/HubKit/Client/SessionStore.swift:6-30`, `SavedHubs.swift:5-43`).
- **Критерії.**
  - Перенесено тести `fh:ios/HubKit/Tests/HubKitTests/Client/SessionStoreTests.swift`.
  - Файл на диску не містить токена у відкритому вигляді (тест шукає байти токена).
- **Залежності:** T1.3. **Етап:** E1. **Оцінка:** 4 год.

### T1.7 Онбординг O1, O1a, O2, O2b
- **Бриф.** Екрани за `fh:ios/FamilyHub/UI/Onboarding/OnboardingStack.swift` і `fh:ios/design/IA.md` §3.
  - **O1:** «Ваші хаби» з T1.5.
  - **O2:** сканер на CameraX 1.7.0 і декодері ZXing 3.5.4, лише QR. Дозвіл камери; при відмові — кнопка
    налаштувань (`fh:ios/FamilyHub/UI/Onboarding/ScannerSheet.swift`).
  - **Вставка:** буфер читаємо лише після натискання; після використання `clearPrimaryClip()`.
  - **Вхідні посилання:**
    - `ACTION_SEND` із текстом посилання — так приходить «Поділитися» з Chrome;
    - `intent-filter` на `familyhub://open`.
  - Посилання `/join` у вигляді https як App Link не реєструємо.
- **Критерії.**
  - UI-тести на FakeHub:
    - QR із `/join#t=…` веде в LinkFlow;
    - `/setup#t=` показує «лише у вебі»;
    - `familyhub://open?hub=X&kind=device` відкриває вставку лише для X.
  - `familyhub://…?t=…` токена не передає.
- **Залежності:** T1.1, T0.6. **Етап:** E1. **Оцінка:** 8 год.

### T1.8 LinkFlow O3–O6, вхід O7, екрани проблем
- **Бриф.**
  - Кроки welcome, name, family, passkey, done для видів invite, owner, device, recovery
    (`fh:ios/FamilyHub/UI/Onboarding/LinkFlowView.swift`, `fh:ios/FamilyHub/Model/Onboarding.swift:235-256`).
  - Погашення: `POST /api/auth/token`, `register/begin`, `register/finish` з `"session_transport":"header"`.
  - Незнайомий хаб: спочатку крок confirmHub.
  - O7: `login/begin` і `login/finish`. Якщо ключа немає, показати «Підключіть цей телефон: Сім'я → Ключі входу →
    Підключити пристрій на іншому пристрої чи у вебі».
  - Проблеми G3, G4–G4c (`LinkFlowView.swift:248-398`) без `cannotAttest`.
  - **Навіть коли discovery каже `app_connect`, погашати напряму.**
  - 429 блокує кнопку на `Retry-After` (`Onboarding.swift:579-588`).
- **Критерії.**
  - UI-тести на FakeHub для всіх чотирьох видів посилань, «мертвого» посилання, 429 і «хаб застарий».
  - **Ручна перевірка на справжньому хабі v1.11.0 з типовим App Attest:** у вебі створено device link, телефон
    сканує QR і входить. Сеанс у вебі називається «Family Hub AI on <модель>». Скриншот додається до PR.
- **Залежності:** T1.5, T1.6, T1.7. **Етап:** E1. **Оцінка:** 8 год.

### T1.9 HubCaller: step-up, повторний вхід, вибір акаунта
- **Бриф.**
  - Один виклик хаба з такою поведінкою (`fh:ios/FamilyHub/Model/ActiveHub.swift:139-167,561-634`):
    - на `403 step_up_required` — один step-up зі спільною церемонією для паралельних викликів, потім повтор;
    - на `401 no_session` — один повторний вхід;
    - скасування мовчки відкочує дію.
  - Вибір акаунта, коли тут ключі кількох людей: `fh:ios/FamilyHub/Model/Ceremonies.swift:52-62`.
- **Критерії.** Перенесено кейси `fh:ios/FamilyHubTests/StepUpHelperTests.swift` (11 штук) на FakeHub, і всі зелені.
- **Залежності:** T1.8. **Етап:** E1. **Оцінка:** 4 год.

---

## E2. Сім'я, хаби, офлайн

### T2.1 Банер зв'язку й оновлення при поверненні
- **Бриф.**
  - `NetworkCallback` і розклад повторів 2, 5, 10, 30 с (`fh:ios/FamilyHub/Model/HubConnection.swift:6-150`).
  - Банер «Немає з'єднання» або «Хаб не відповідає»; поки немає мережі, вміст притемнений і не реагує на дотики.
  - На `ON_START` з `ProcessLifecycleOwner`:
    - збільшити `refreshEpoch`;
    - перечитати discovery, якщо додаток був у фоні понад 300 с (`fh:ios/FamilyHub/Model/ActiveHub.swift:237-255`).
- **Критерії.**
  - Перенесено кейси `fh:ios/FamilyHubTests/Connection/*` (14), і всі зелені.
  - UI-тест `fakeBreak offline`: банер з'являється, а після відновлення зникає.
- **Залежності:** T1.9. **Етап:** E2. **Оцінка:** 6 год.

### T2.2 Знімок і запуск зі знімка
- **Android (з аудиту T6.1).** Після смерті процесу людина зараз потрапляє на O1 чи крайню ліву вкладку: стан живе лише
  у `ViewModel`. Відновлювати через `SavedStateHandle` несекретне: вибрану вкладку, текст адреси O1a, хаб O7. Токен
  посилання (O3–O6) не зберігати ніколи (`Onboarding.kt`, `OnboardingStep.Link`).
- **Бриф.**
  - Порт `fh:ios/HubKit/Sources/HubKit/Snapshot/*`: ≤4 МіБ, ≤16 файлів, імена файлів з HMAC.
  - Файли шифруємо AES-GCM-ключем Keystore у `noBackupFilesDir`.
  - Запуск зі знімка й сесії одразу дає стан `ready`, але **жоден виклик не йде до вердикту discovery**.
  - Знімок стираємо, коли людина виходить, змінюється чи прибирає хаб.
- **Рішення користувача (15.12.2026).**
  - HMAC-ключ для імен файлів знімка лежить у Keystore, а не у файлі із сіллю (PLAN, 6.5).
  - Якщо хаб відкинув сесію на запуску зі знімка, людина одразу потрапляє на O7, без проміжної пропозиції увійти знову.
- **Критерії.**
  - Перенесено кейси `SnapshotStoreTests` і `SnapshotHardeningTests`.
  - Перенесено кейси `fh:ios/FamilyHubTests/Snapshot/*`, тобто `SnapshotLaunchTests` і `SnapshotReviewTests`.
- **Залежності:** T2.1. **Етап:** E2. **Оцінка:** 8 год.

### T2.3 Кілька хабів і S1
- **Бриф.**
  - Активація й видалення хаба: `fh:ios/FamilyHub/Model/AppModel.swift:99-147`. Видалення хаба стирає його знімки
    (`AppModel.wipeSnapshots`, T2.2), як і вихід.
  - Після перемикання хаба відкривається крайня ліва вкладка.
  - Екран S1 «Хаб»: `fh:ios/FamilyHub/UI/Hubs/HubSettingsView.swift`.
- **Критерії.** UI-тест `fakeSecondHub YES`:
  - перемикання хабів працює;
  - видалення хаба з підтвердженням працює;
  - відповідь старого хаба після перемикання відкидається (юніт-тест).
- **Залежності:** T2.2. **Етап:** E2. **Оцінка:** 6 год.

### T2.4 F1 Сім'я, F10 Вигляд, мова
- **Бриф.** Корінь вкладки Сім'я за `fh:ios/FamilyHub/UI/Family/FamilyTab.swift`.
  - Пункт «Мова» відкриває `Settings.ACTION_APP_LOCALE_SETTINGS`, але цей екран є лише з API 33. На API 30–32 (minSdk 30)
    системного вибору мови для додатка немає: там пункт відкриває власний список 13 мов
    (`AppCompatDelegate.setApplicationLocales`, `autoStoreLocales` уже в маніфесті), а підпис `ios_language_footer`
    («мову вибирають у Налаштуваннях») показуємо лише на API 33+.
  - Пункт «Сповіщення» видно лише за умови `push`; без B1 він веде на пояснення (T5.3).
- **Критерії.**
  - Перенесено кейси `fh:ios/FamilyHubTests/Family/FamilyModelTests.swift`.
  - Roborazzi-знімки у трьох станах: завантаження, дані, помилка.
- **Залежності:** T1.9. **Етап:** E2. **Оцінка:** 6 год.

### T2.5 F2 Запрошення, F3 Людина, F4 Відновлення, O10
- **Бриф.**
  - Екрани за таким кодом:
    - `fh:ios/FamilyHub/UI/Family/InviteSheet.swift`;
    - `PersonSheet.swift`;
    - `RecoveryView.swift`;
    - `RecoveryNoticeSheet.swift`.
  - QR генерує ZXing core.
  - «Поділитися» відкриває `Intent.createChooser`.
  - Копіювання ставить `ClipDescription.EXTRA_IS_SENSITIVE`.
- **Критерії.** Перенесено кейси `RecoveryModelTests` і `NoticeAndPartsTests`. Посилання з'являється один раз і не
  потрапляє в логи; це перевіряє тест логера.
- **Залежності:** T2.4. **Етап:** E2. **Оцінка:** 8 год.

### T2.6 F5–F7 Ключі входу й «Підключити пристрій»
- **Бриф.** Екрани за `fh:ios/FamilyHub/UI/Family/PasskeysView.swift:19,191,332`.
  - Додати ключ: `me/passkeys/begin` і `finish`.
  - Перейменувати ключ.
  - Видалити ключ. Якщо це ключ цього телефона, прибрати його і з Keystore.
  - Device link: QR, копіювати, поділитися, «Новий» після закінчення терміну, 409 при ліміті.
- **Критерії.** Перенесено кейси `fh:ios/FamilyHubTests/Family/SignInScreensTests.swift` «Passkeys» (21), і всі
  зелені.
- **Залежності:** T2.4. **Етап:** E2. **Оцінка:** 6 год.

### T2.7 F8 Сеанси, F11 Журнал, F12/F13 Видалення
- **Бриф.**
  - Екрани за такими файлами:
    - `fh:ios/FamilyHub/UI/Family/SessionsView.swift`;
    - `AuditView.swift`;
    - `DeleteView.swift`.
  - Журнал підвантажує сторінки по 50.
  - `502 upstream` у видаленні називає модуль.
  - Farewell не закривається.
- **Критерії.** Перенесено кейси `fh:ios/FamilyHubTests/Family/LogAndDeleteTests.swift`.
- **Залежності:** T2.4. **Етап:** E2. **Оцінка:** 6 год.

---

## E3. Сервіси й вкладки модулів

### T3.1 Моделі модулів, іконки, палітра
- **Бриф.**
  - Моделі й клієнт `account/modules/*` та `icons`.
  - Перевірка PNG: ≤128 КіБ, квадрат 64–512, CRC, нічого після IEND (`fh:ios/HubKit/Sources/HubKit/Icons/PNGCheck.swift`).
  - Кеш іконок у `cacheDir`.
  - `TilePalette`: FNV-1a над UTF-16.
- **Критерії.** Перенесено кейси `fh:ios/HubKit/Tests/HubKitTests/Icons/IconTests.swift`.
- **Залежності:** T1.3. **Етап:** E3. **Оцінка:** 8 год.

### T3.2 C1 Сервіси, C2 Сервіс, доступ
- **Бриф.**
  - Екрани за такими файлами:
    - `fh:ios/FamilyHub/UI/Services/ServicesTab.swift`;
    - `ServiceView.swift`;
    - `AccessSheet.swift`;
    - `ServicesModel.swift:68-69` (хто що бачить).
  - Закріплення вкладки: `PUT /api/me/tabs/{id}`, оптимістично.
- **Критерії.** Перенесено кейси `ServicesModelTests` і `ModuleAccessTests`.
- **Залежності:** T3.1, T2.1. **Етап:** E3. **Оцінка:** 10 год.

### T3.3 Sealed-поля: OAEP, DER, ключ
- **Бриф.**
  - Порт `fh:ios/HubKit/Sources/HubKit/Sealed/*`. EME-OAEP SHA-256 / MGF1-SHA-256 з label — власний код над
    `RSA/ECB/NoPadding`.
  - Сувора перевірка SPKI.
  - Мітки форм: `fh:pkg/contract/sealed/sealed.go:75-84`.
- **Критерії.**
  - Зелені `oaep-known-answers.json`, `sealed-form-vector.json` і `webcrypto-vector.json`; вони скопійовані у
    `vectors/` з SHA-256.
  - CI job `reference`: наш `kotlin-vector.json`, підкладений замість `testdata/swift-vector.json` у клоні `fh:`,
    проходить `go test ./pkg/contract/sealed -run TestSwiftVector`.
- **Залежності:** T0.2. **Етап:** E3. **Оцінка:** 8 год.

### T3.4 C3 Налаштування модуля
- **Бриф.**
  - Форма налаштувань за такими файлами:
    - `fh:ios/FamilyHub/UI/Services/SetupSheet.swift`;
    - `SetupForm.swift`;
    - `FieldRow.swift`.
  - Типи полів:
    - text;
    - secret;
    - sealed (T3.3);
    - datetime — у часовому поясі людини, у форматі RFC 3339;
    - невідомий тип показує «оновіть додаток».
  - `key_expired` перечитує форму.
  - Кнопка дії стоїть над клавіатурою (`imePadding`).
- **Критерії.**
  - Перенесено кейси `SetupFormTests`.
  - UI-тест `fakeLongForms YES`: усі поля досяжні з відкритою клавіатурою.
- **Залежності:** T3.2, T3.3. **Етап:** E3. **Оцінка:** 8 год.

### T3.5 Вкладки модулів
- **Бриф.**
  - Список вкладок і закріплення (`fh:ios/FamilyHub/UI/ModuleTabs/ModuleTabList.swift`).
  - Екран документа: секції, бейджі, посилання з хостом, до двох дій у шапці.
  - Свайп-дії, деструктивні справа, і меню довгим натисканням.
  - `confirm` перед дією; `refresh_after`.
  - `422` показує речення модуля.
  - Іконки модулів — з колонки lucide `fh:docs/snippets/tab-icons.json`.
- **Критерії.**
  - Перенесено кейси `ModuleTabListTests`, `ModuleTabModelTests` і `TabPinTests`.
  - Тест: кожна іконка з `tab-icons.json` має Android-ресурс.
- **Залежності:** T3.2. **Етап:** E3. **Оцінка:** 10 год.

### T3.6 Форми модулів (без `seal: device`)
- **Бриф.**
  - Форма модуля за `fh:ios/FamilyHub/UI/ModuleTabs/ModuleFormSheet.swift` і `ModuleFormModel.swift`.
  - `form_refused` показуємо біля названого поля.
  - На `key_expired` повторюємо один раз.
  - Підказки автозаповнення беремо з `fh:docs/snippets/autocomplete.json` і зіставляємо з Android autofill hints.
  - Поля `seal: device` — у T8.5.
- **Зміни у v1.16.0.**
  - Нові типи полів `textarea`, `emoji`, `choice`, `people` (варіанти — в `options`), ознаки `scan: qr`,
    `pins: receiver`, `help`.
  - Форму, ключі полів якої не унікальні чи не відповідають `^[a-z][a-z0-9_]{0,31}$`, не малюємо й не надсилаємо.
  - `confirm` у відповіді без правил R1–R9 не відкриваємо; `bundle` у стані форми — це T8.5.
- **Критерії.** Перенесено кейси `ModuleFormTests` і `FormModelsTests` (крім device-форм).
- **Залежності:** T3.5, T3.3. **Етап:** E3. **Оцінка:** 6 год.

### T3.7 C4 Підключення асистента
- **Бриф.**
  - Порт `fh:ios/FamilyHub/UI/Services/AssistantConnect.swift` і `BrowserKeyStep.swift`.
  - ChatGPT відкриваємо в Custom Tab, Claude — через `ACTION_VIEW`.
  - Повернення ловимо на `ON_RESUME`.
  - Крок «ключ браузера» відкриває `/join#t=…` у Custom Tab.
- **Критерії.**
  - Перенесено кейси `AssistantConnectTests`.
  - Ручна перевірка на справжньому хабі: після кроку браузерний ключ з'являється в списку F5.
- **Залежності:** T3.2, T2.6. **Етап:** E3. **Оцінка:** 2 год.

---

## E4. Адмінка

### T4.1 Модель адмінки й A1
- **Бриф.**
  - Клієнт `api/admin/*` і `AdminStore` зі знімком.
  - Головна адмінки (`fh:ios/FamilyHub/UI/Admin/AdminTab.swift`).
  - Модулі й тривоги опитуємо кожні 60 с, поки вкладка на передньому плані.
  - `403` показує `NoAccessView`.
- **Критерії.** Перенесено кейси `AdminLogicTests` і `AdminStoreTests`.
- **Залежності:** T2.2. **Етап:** E4. **Оцінка:** 8 год.

### T4.2 A2–A4 Сім'ї й збережені дані
- **Бриф.** Екрани за `fh:ios/FamilyHub/UI/Admin/AdminFamilies.swift:9,120,253`: створення сім'ї з QR власника,
  аркуш сім'ї, видалення з набором назви, очищення збережених даних.
- **Критерії.** UI-тести на FakeHub для створення й видалення сім'ї.
- **Залежності:** T4.1. **Етап:** E4. **Оцінка:** 8 год.

### T4.3 A5 Розгортання, A10 Задача
- **Бриф.**
  - План розгортання й деплой за `fh:ios/FamilyHub/UI/Admin/AdminDeploy.swift`.
  - Сторінка задачі за `AdminJobs.swift`: опитування кожну секунду до завершення.
- **Критерії.** Перенесено кейси `DeployModelTests`.
- **Залежності:** T4.1. **Етап:** E4. **Оцінка:** 10 год.

### T4.4 A6–A9 Сторінка модуля
- **Бриф.**
  - Сторінка модуля за `fh:ios/FamilyHub/UI/Admin/AdminModulePage.swift`: start, stop, rollback, видимість, видалення
    з keep чи wipe.
  - Секрети з правилом імені `[A-Z][A-Z0-9_]{0,63}`, крім `HUB_KEK` і `HUB_DB_URL`.
- **Зміни у v1.16.0.** Посилання на репозиторій і «Що нового» iOS відкриває в зовнішньому браузері.
- **Критерії.** Unit-тест правил імен секретів, UI-тест видалення.
- **Залежності:** T4.3. **Етап:** E4. **Оцінка:** 6 год.

### T4.5 A11–A13 Тривоги, Telegram, allowlist, журнал хаба
- **Бриф.** Екрани за `fh:ios/FamilyHub/UI/Admin/AdminSystem.swift`. Журнал хаба повторно використовує T2.7.
- **Критерії.** UI-тест Telegram: тестове повідомлення і помилка.
- **Залежності:** T4.1, T2.7. **Етап:** E4. **Оцінка:** 4 год.

---

## E5. Підтвердження без пушу

### T5.1 Список і банер підтверджень
- **Бриф.**
  - `GET /api/me/confirms` кожні 20 с, поки оболонка на передньому плані (`fh:ios/FamilyHub/Confirm/ConfirmViews.swift:5-55`).
  - Банер у верхній частині оболонки.
  - Моделі за `fh:ios/HubKit/Sources/HubKit/Confirm/ConfirmModels.swift`.
- **Критерії.**
  - Опитування зупиняється на `ON_STOP`; це перевіряє тест.
  - Відповідь `404` старого хаба означає «немає».
- **Залежності:** T2.1. **Етап:** E5. **Оцінка:** 5 год.

### T5.2 Аркуш для `requires: any`
- **Бриф.**
  - На аркуші: мітка модуля, title, lines як звичайний текст, великий код і відлік до `expires_at`.
  - «Схвалити» — це `POST /api/me/confirms/{id}` з `{"decision":"approved"}`, через HubCaller зі step-up
    (`fh:docs/PUSH.md:487-492`).
  - «Відхилити» — це `{"decision":"denied"}`, без біометрії.
  - Обробка відповідей: `409` показує, хто вирішив; `410` означає «прострочено»; `403 device_required` означає
    «підтвердьте на iPhone».
  - Для `requires: device` або бандла (поле `web: false` у списку) показуємо лише «Відхилити» і пояснення.
- **Зміни у v1.16.0.** Запит на пару (`trust`) завжди `requires: device`, тож його теж можна лише відхилити. Після
  закриття аркуша відкриті екрани модулів перечитуються.
- **Критерії.**
  - FakeHub-тести:
    - схвалити;
    - відхилити;
    - 409;
    - 410;
    - `device_required`.
  - Ручна перевірка на справжньому хабі з модулем, що створює `requires: any`.
- **Залежності:** T5.1, T1.9. **Етап:** E5. **Оцінка:** 8 год.

### T5.3 «Сповіщення й дзвінки» без пушів
- **Бриф.**
  - Перемикачі модулів: `GET/PUT /api/me/notify*` (маршрут не вимагає сесії додатка, `fh:internal/notify/switches.go:118`).
  - Чесний текст: «Сповіщення й дзвінки на Android з'являться пізніше; поки відкривайте додаток, щоб побачити
    підтвердження».
  - Новий рядок `android.*` перекладено 13 мовами.
- **Критерії.** UI-тест: перемикач оптимістичний, а при помилці відкочується.
- **Залежності:** T2.4. **Етап:** E5. **Оцінка:** 3 год.

---

## E6. Мови, доступність, реліз

### T6.1 Android-рядки й переклади
- **Бриф.**
  - Рядки, які згадують iPhone, Face ID, Touch ID, Safari, iCloud, Apple, App Store чи iOS-назву застосунку Налаштувань,
    отримують Android-текст під **тим самим** ресурсним ім'ям: `tools/android-wording.json` (англійський коментар і
    текст кожної з 13 мов разом з текстом каталогу, під який його писали). Генератор `tools/xcstrings2android.py` підставляє
    його і падає, коли ключа немає, бракує мови, змінено плейсхолдери або каталог еталона змінив текст.
  - Нові рядки лише для Android — у `strings_android.xml` кожної мови.
  - Переклади за `fh:ios/scripts/l10n/translator-instructions.md`, але з термінами Android і Google: «цей пристрій»,
    «відбиток пальця, обличчя або блокування екрана», Google Play, браузер.
  - Passkey — словом Google, як у перекладах AOSP CredentialManager і довідці Google Account, а не Apple:
    uk «ключ доступу», nl «toegangssleutel», pl «klucz dostępu», pt-BR «chave de acesso»,
    zh-Hant «密碼金鑰»; в інших мовах слова Apple і Google збігаються. Шлях на вебсайті хаба («Сім’я → …») лишає
    назву сторінки вебсайту (mcp-gatekeeper `v0.9.0`, `ui/src/i18n`, `passkeys.title`).
- **Критерії.**
  - Тест T0.4 (`LocalizationTest`) зелений для всіх мов.
  - `PlatformWordingTest` падає, якщо будь-який рядок будь-якої мови називає річ iOS, разом із локалізованими формами
    (польське «iPhonie», китайське 面容ID, французькі «Réglages»); винятки з причинами — у тесті, і код їх не вживає.
  - `python3 tools/test_xcstrings2android.py` зелений; генератор на клоні еталона не дає diff (CI job `reference`).
- **Залежності:** T5.3. **Етап:** E6. **Оцінка:** 10 год.

### T6.2 Доступність і RTL
- **Бриф.**
  - Великі екрани (з аудиту T6.1): target 36 ігнорує блокування орієнтації й розміру на планшетах і розкладних. Оболонка
    на ширині medium/expanded — `NavigationRail` замість нижньої `NavigationBar` (`NavigationSuiteScaffold`,
    нова залежність `material3-adaptive-navigation-suite`); екрани онбордингу вже обмежені шириною й прокручуються.
  - TalkBack: підписи й ролі.
  - Масштаб шрифту до 200 % без обрізання: аналог `AdaptiveHStack`, `fh:ios/FamilyHub/UI/Common/AdaptiveLayout.swift`.
  - Арабська з дзеркаленням.
  - `ANIMATOR_DURATION_SCALE`.
  - Хаптика за `fh:ios/README.md:432-456`.
- **Критерії.**
  - Roborazzi-знімки ключових екранів з `ar` і `fontScale 2.0`.
  - Accessibility Scanner (або Compose `assertAccessibility`) без помилок на O1, F1 і C1.
- **Залежності:** T6.1. **Етап:** E6. **Оцінка:** 8 год.

### T6.3 Реліз
- **Бриф.**
  - Ключ завантаження; Play App Signing; R8 з правилами для kotlinx.serialization.
  - `./gradlew bundleRelease`.
  - Внутрішнє тестування Play з target API 36.
  - Data safety. Мережа йде лише до хабів, які обрала людина; аналітики немає.
- **Критерії.**
  - AAB завантажено у внутрішній трек.
  - Release-збірка проходить T1.8 вручну на справжньому хабі.
- **Залежності:** T6.2. **Етап:** E6. **Оцінка:** 8 год.

### T6.4 UI-тести на FakeHub
- **Бриф.** Перенеси сценарії з `fh:ios/FamilyHubUITests/*`: ServicePage, ModuleTabAction, ModuleForm, KeyboardSafeForm,
  HubRemove. Сценарії Confirm і DeviceForm — лише ті, що не потребують B2.
- **Критерії.** Сценарії зелені в CI на емуляторі (Gradle Managed Devices, API 34).
- **Залежності:** T6.2. **Етап:** E6. **Оцінка:** 6 год.

---

## E7. Пуші й дзвінки (B1)

### T7.1 Формат пушу (можна до виправлень сервера)
- **Бриф.** Порт `fh:ios/HubKit/Sources/HubKit/Push/PushPayload.swift` і `PushSeen.swift`:
  - ChaCha20-Poly1305;
  - AAD `fhpush1|<bundle>|<device>`;
  - паддинг 256;
  - перевірки після відкриття.
- **Критерії.** `fh:docs/snippets/push-vector.json` зелений: 3 випадки й 4 відмови.
- **Залежності:** T0.2. **Етап:** E7. **Оцінка:** 6 год.

### T7.2 Публічний клієнт сповіщень і пуші FakeHub (можна до виправлень сервера)
- **Бриф.**
  - Перенеси `PublicNotifyClient` і `CallRetry`: 1 с з подвоєнням, `Retry-After` до 60 с, до `exp + 15 с`.
  - Перенеси `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHubPush.swift`.
- **Критерії.** Перенесено кейси `PublicNotifyClientTests` і `FakeHubPushTests`.
- **Залежності:** T7.1. **Етап:** E7. **Оцінка:** 6 год.

### T7.3 FCM і реєстрація пристрою
- **Бриф.**
  - Firebase BoM 35.3.0 і messaging.
  - Реєстрація за контрактом, який зафіксує серверне виправлення B1 (поля, назва, `FH_APP_BUNDLES`).
  - Seal-ключ шифрується ключем Keystore без `setUnlockedDeviceRequired`.
  - Ідентифікатор пристрою: 18 випадкових байтів у b64u.
  - Цикл реєстрації такий самий, як у `fh:ios/Shared/PushRegistrar.swift`: послідовний, повтори 5, 20, 60 с,
    видалення під час виходу.
- **Критерії.**
  - Хаб із виправленням B1 приймає реєстрацію Android-платформи.
  - Тестовий пуш з налаштувань доходить.
- **Зміни у v1.16.0.** Нове необов'язкове поле реєстрації `confirm_features`; `["trust"]` надсилаємо лише після T8.4.
- **Зроблено за v1.23.0.** Реєстрація й цикл — `PhoneDevice`; те, чого один на процес, — `familyhub.app.push.AppPushes`.
  Токен іде лише на хаб із `fcm` у discovery. Телефон без Google Play services і збірка без `app/google-services.json`
  працюють без пушів.
- **Залежності:** T7.2, **B1** (PR прийнято, реліз, оновлений хаб, relay з Firebase). **Етап:** E7. **Оцінка:** 10 год.

### T7.4 Сповіщення
- **Бриф.**
  - `onMessageReceived` розшифровує пуш і будує сповіщення: група = модуль, відправник = `module_name`.
  - Термінові йдуть у канал `IMPORTANCE_HIGH`; повтори протягом 24 год — тихо.
  - Натискання маршрутизуємо як `fh:ios/FamilyHub/Push/PushCenter.swift:282-308`: чужий https-хост спершу питає.
  - Кожен high-priority пуш закінчується видимим сповіщенням.
- **Зроблено (2026-12-29).** Канали `urgent` (HIGH), `alerts` і `quiet` (LOW); `quiet`, `collapse` і `live` у `PushPayload`;
  повтор за 24 год — у тихому каналі (`FilePushSeenStore` у `noBackupFilesDir/push/`); група на модуль із підсумковим
  сповіщенням; на заблокованому екрані з прихованим вмістом — лише назва застосунку й «Нове сповіщення»; маршрути
  натискання (`AppModel.openNotification`): підтвердження, `live`, посилання, модуль, інший хаб.
  Натискання несе лише `r`/`s` і відкриває їх заново ключем телефона. Крок над вкладками натискання закриває, а крок з
  одноразовим посиланням — чекає, доки його закриють.
- **Відмінності від iOS.** На хабі без сесії підтвердження не відкривається. Із ключами телефона аркуш читає запит за `cap` із
  самого пуша (T8.4), без них — зі списку сесії.
- **Лишилося.** Ручна перевірка на справжньому телефоні: пуш на заблокований екран, вигляд груп у шторці, натискання.
- **Залежності:** T7.3. **Етап:** E7. **Оцінка:** 10 год.

### T7.5 Дзвінки
- **Бриф.**
  - Core-Telecom 1.1.0: `CallsManager.addCall`, CallStyle протягом 5 с, FGS `phoneCall`, `MANAGE_OWN_CALLS`.
  - Стан дзвінка опитуємо кожні 3 ± 0,5 с.
  - Відповідь і відхилення: через `CallRetry`.
  - Озвучення через `TextToSpeech` з визначенням мови (`fh:ios/Shared/CallCoordinator.swift`, `CallSpeaker.swift`).
  - Full-screen intent лише з `canUseFullScreenIntent()`; якщо його немає — heads-up.
- **Зміни у v1.16.0.** Контракт уточнено: `title` — той, хто дзвонить, назва модуля — handle.
- **Критерії.** Перенесено кейси `CallCoordinatorTests` (21). Ручна перевірка: дзвінок на заблокованому телефоні;
  відповідь із годинника, якщо він є.
- **Зроблено (2026-12-30), за v1.23.0.** `familyhub.app.calls`: `CallCoordinator` (стан дзвінка, порт
  `fh:ios/Shared/CallCoordinator.swift`), `TelecomCalls` (Core-Telecom), `CallService` (FGS `phoneCall`), `CallNotifications`
  (CallStyle), `CallActivity` (екран поверх заблокованого), `SystemSpeaker` (`TextToSpeech`, мова — `TextClassifier`). Тестовий
  дзвінок із вебу хаба дзвонить так само. Усі кейси `CallCoordinatorTests` перенесено: `CallCoordinatorTest`,
  `SpeechLanguageTest`, `PushInboxTest`; на пристрої — `CallScenarios` (API 30, 34, 36).
- **Відмінності від iOS.**
  - Пуш, який не може дзвонити (минув `exp`, повтор, не відкрився), нічого не показує: правила Apple «кожен VoIP-пуш — дзвінок»
    тут немає.
  - Дзвінок, який телефон не прийняв (уже йде інший) чи обірвав через помилку, не може прийняти чи прочитати вголос, стає
    терміновим сповіщенням із текстом. iOS його мовчки відкидає.
  - Читає рушій мовлення з налаштувань телефона, голосом, що працює без мережі, коли для цієї мови такий є.
  - Екран дзвінка — наш, без кнопок гучності й мікрофона. Звук одразу йде на динамік, якщо не під'єднано гарнітуру.
  - Дзвонить канал сповіщень «Дзвінки» мелодією телефона, тож «Не турбувати» глушить звук, а не дзвінок.
  - Без дозволу на повноекранні сповіщення (Android 14+) темний екран не вмикається: телефон дзвонить, а сповіщення з кнопками
    видно, коли людина ввімкне екран. Рядок про цей дозвіл у налаштуваннях — T7.6.
- **Лишилося.** Ручна перевірка на справжньому телефоні: дзвінок через FCM на заблокований екран, відповідь із годинника.
- **Залежності:** T7.4. **Етап:** E7. **Оцінка:** 16 год.

### T7.6 Налаштування й декларації Play
- **Бриф.**
  - Повний екран «Сповіщення й дзвінки»: пристрої, «дзвонити на цей пристрій», тест.
  - Дозвіл `POST_NOTIFICATIONS` уже питає T7.3: один раз, на першому хабі з `fcm`. Тут — рядок «вимкнено в
    налаштуваннях» і, за потреби, екран із поясненням перед системним питанням (`PushPermissionView`).
  - Якщо `canUseFullScreenIntent()` каже ні — рядок «дзвінки не вмикають екран» із переходом у системні налаштування
    (`ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT`).
  - Декларації FGS `phoneCall` (відео) і full-screen intent у Play Console; що написати — `docs/RELEASE.md`.
- **Критерії.**
  - Перенесено кейси `NotifySettingsModelTests` і `PushFlowTests`.
  - Декларації в Play Console прийняті.
- **Зроблено (2027-01-01), за v1.23.0.** Повна сторінка: «My devices» (дзвонити, видалити, тести), рядки «сповіщення
  вимкнено» й «дзвінки не вмикають екран», екран перед системним питанням (`PushPermissionScreen`). Видалений телефон не
  реєструється на хабі, доки людина не поверне його. Тексти декларацій і сценарій відео — `docs/RELEASE.md`. Кейси
  `NotifySettingsModelTests` — `NotifyDevicesTest` і `NotifySettingsModelTest`; `PushFlowTests` —
  `NotificationsQuestionTest`, `PhonePushTest`, `PhoneDeviceTest`, `NotificationTapTest`.
- **Відмінності від iOS.** «Not Now» не ставить системного питання, але телефон лишається на хабі, бо дзвінкам дозвіл
  iOS теж не потрібен. Рядків Apple Watch немає. Тестів для iPhone з Android немає.
- **Лишилося.** Власник: декларації в Play Console і відео. Ручна перевірка тесту на справжньому телефоні.
- **Залежності:** T7.5. **Етап:** E7. **Оцінка:** 10 год.

---

## E8. Ключі пристрою (B2)

### T8.1 Формат підтверджень (можна до виправлень сервера)
- **Бриф.**
  - Порт `fh:ios/HubKit/Sources/HubKit/Confirm/ConfirmFormat.swift` і `ConfirmCrypto.swift`, крім HPKE:
    - Tuple, `kid`, відбиток;
    - X9.63;
    - перетворення DER ↔ r‖s;
    - хеш запиту;
    - рішення.
- **Критерії.**
  - `fh:docs/snippets/confirm-vector.json` (частини без HPKE) зелений.
  - CI: наш `kotlin-vector.json`, підкладений у клон `fh:`, проходить `go test ./pkg/contract/confirm -run TestSwiftVector`.
- **Залежності:** T0.2. **Етап:** E8. **Оцінка:** 8 год.

### T8.2 HPKE (можна до виправлень сервера)
- **Бриф.**
  - Запечатування конверта: Tink 1.24.0, DHKEM(P-256), HKDF-SHA256, AES-256-GCM, порожній AAD.
  - Відкриття бандла: власний DHKEM-decap поверх `KeyAgreement("ECDH")`. У тесті ключ програмний; у T8.3 це буде
    Keystore.
  - Обмеження й паддинг: `fh:pkg/contract/confirm/dsealed.go`, `envelope.go`.
- **Критерії.**
  - Бандл, конверт і відмови з `confirm-vector.json` зелені.
  - Go відкриває наш конверт (зворотна перевірка в CI).
  - У `vectors/confirm/kotlin-vector.json` конверт запечатує наш Kotlin. Після T8.1 там лежить конверт, який
    запечатав Go (копія з `confirm-vector.json`).
- **Залежності:** T8.1. **Етап:** E8. **Оцінка:** 10 год.

### T8.3 Ключі пристрою в Keystore
- **Android (з аудиту T6.1).** Платформний `BiometricPrompt` (`BiometricUserVerifier`, T1.5) скасовується при повороті
  й складанні/розкладанні: людина бачить «скасовано» і тисне ще раз. AndroidX `androidx.biometric.BiometricPrompt` на
  `FragmentActivity` переживає зміну конфігурації. Перейти на нього разом із промптом ключів пристрою; нова залежність.
- **Android (з ревью T6.1).** `PasskeyError.USER_VERIFICATION_UNAVAILABLE` означає і «немає блокування екрана»
  (`KeystoreAppKeyStore`), і «немає активності» чи «біометрія недоступна» (`BiometricUserVerifier`). Застосунок на всі
  три показує `android_no_screen_lock` з кнопкою налаштувань безпеки. Розділити помилку (або звіряти
  `KeyguardManager.isDeviceSecure` перед цим текстом) разом із переходом на AndroidX-промпт.
- **Бриф.** Ключі за PLAN 6.5:
  - **sign:** біометрія на кожне використання, недійсний після нової біометрії;
  - **agree:** `PURPOSE_AGREE_KEY`, тайм-аут кілька секунд;
  - **bundle:** без автентифікації.
  - Лише на API 31+; нижче — «недоступно на цьому телефоні».
  - Доказ `fh-device-keys/v1`.
  - Реєстрація за контрактом, який зафіксує серверне виправлення B2.
  - Якщо біометрія змінилася, ключі вважаються втраченими і їх треба створити знову.
- **Зміни у v1.16.0.** Потрібен виклик, який однією біометрією відмикає лише agree (автозаповнення форм, T8.5).
- **Критерії.**
  - Instrumented-тест: один BiometricPrompt відмикає sign і agree.
  - Хаб із виправленням B2 приймає `keys` від Android.
- **Залежності:** T8.2, **B2** (PR прийнято, реліз, оновлений хаб). **Етап:** E8. **Оцінка:** 8 год.

### T8.4 Рушій і аркуш для `requires: device`
- **Бриф.**
  - Порт `ConfirmEngine` і `ReceiverPins`.
  - Аркуш за `fh:ios/FamilyHub/Confirm/ConfirmSheet.swift`:
    - бандл перевіряємо до біометрії;
    - крок «Довіряти X?»;
    - конверт ≤4 КіБ;
    - значення `show` під `FLAG_SECURE` і ховаються на `onPause`.
  - Список довірених отримувачів.
  - Відповідь іде через публічний маршрут із `cap` з `GET /api/me/confirms/{id}?device=`.
- **Зміни у v1.16.0.**
  - Аркуш пари (`trust`): схвалити можна лише після збігу коду, код зберігається 10 хвилин. Формат — ERG-4KR1P.
  - Після цього реєстрація каже `confirm_features: ["trust"]`.
  - `confirm` у відповіді вкладки чи форми відкриваємо за правилами R1–R9 (`fh:docs/CONTRACT.md`, «A confirmation in
    place»).
  - Пара й R1–R9 в оцінку не входили.
- **З T8.3.**
  - Один промпт на Android дає **один** підпис `sign` (тайм-аут 0), а схвалення з конвертом потребує двох: підпису
    конверта й підпису рішення (`ConfirmEngine.swift`: `keys.sign` двічі). Тож таке схвалення попросить біометрію
    двічі. Вирішити до початку: другий промпт чи інший захист ключа `sign`.
  - `agree` працює `KeystoreDeviceKeys.AGREE_SECONDS` секунд після промпта: бандл відкривати одразу.
  - Розділ «Підтвердження» в «Сповіщення й дзвінки» поки є лише в debug-збірці (`LiveAppEnvironment.phone`): телефон із
    ключами отримує запити `requires: device`, на які відповідає ця картка. Прибрати умову `BuildConfig.DEBUG`.
- **Критерії.** Перенесено кейси `ConfirmEngineTests` і `ConfirmSheetModelTests` (21), і всі зелені.
- **З T10.4: `mint`** (хаб v1.21.0, `fh:docs/CONTRACT.md`, «Minting a bundle»). Рішення v2, бандл у відповіді, генератор
  (`fh:docs/snippets/generate-vector.json`). Після цього вектор підтверджень у job `reference` перевести з v1.20.1 на чинний тег,
  а рядкам `confirm_done_rules`, `confirm_mint_header` і `confirm_mint_made` дати текст Android (`PlatformWordingTest`).
- **Стан.** Зроблено за family-hub v1.23.0. Схвалення з конвертом просить біометрію двічі: захист ключа `sign` не
  послаблено (рішення власника). Реєстрація каже `confirm_features: ["trust", "mint"]`. Зроблено й `pins: receiver`:
  код із такого поля тримаємо 10 хвилин для аркуша пари, а форму, у якої воно зникло, не малюємо. Не зроблено:
  компактний вигляд запиту (R5), очікування запиту (R6) і біометрію без «Схвалити» (R8). Вручну на телефоні з Vault не
  перевірено.
- **Залежності:** T8.3, ERG-4KR1P. **Етап:** E8. **Оцінка:** 10 год.

### T8.5 Форми з `seal: device`
- **Бриф.**
  - `DeviceGate` і запечатування бандла для форми: `fh:docs/PUSH.md`, «Forms sealed to the device».
  - Піни sealed-форм.
- **Зміни у v1.16.0.** Запечатане автозаповнення: стан форми має `bundle`, правила A1–A5 і C1–C5 у `fh:docs/CONTRACT.md`
  та `fh:docs/PUSH.md`, вектор `fh:docs/snippets/prefill-vector.json`. В оцінку не входило.
- **Критерії.**
  - Перенесено кейси `DeviceFormModelTests` і `FormSealPinsTests`.
  - Ручна перевірка: форма Vault на хабі з виправленням B2.
- **Стан.** Зроблено за family-hub v1.23.0, разом із запечатаним автозаповненням. Відкриті значення накриваються на
  `onPause` і стираються на `onStop` (на iOS — через 60 секунд у фоні), вікно форми під `FLAG_SECURE`. Форму Vault на
  справжньому хабі вручну не перевірено.
- **Залежності:** T8.4. **Етап:** E8. **Оцінка:** 6 год.

---

## E9. App connect (B3 або хаб з `none`)

### T9.1 App connect у Custom Tab
- **Бриф.**
  - Порт `fh:ios/HubKit/Sources/HubKit/Auth/AppConnect.swift` і `fh:ios/FamilyHub/Model/AppConnectFlow.swift`.
  - PKCE.
  - Відкриваємо `/connect-app#c=…&s=…` або `/join#t=…&c=…&s=…` у Custom Tab.
  - `intent-filter` на `familyhub://connect`.
  - Суворий розбір колбека: `state` і `iss` перевіряємо першими.
  - Обмін коду, потім погашення device link.
  - Вмикається лише тоді, коли discovery має `app_connect` і не має `app_attest`; з T9.3 — також із `android_key_attestation`.
- **Критерії.**
  - Перенесено кейси `AppConnectTests` (колбек), і всі зелені.
  - Код з іншим `iss` не доходить до обміну.
- **Перевірено на емуляторі (27.12.2026).** `/join` у Custom Tab проходить до кінця. `/connect-app` хаб у Chrome не віддає
  (403, блокер **B5**); з підміненим на тестовому проксі заголовком решта шляху проходить.
  Правки після ревʼю теж пройдено: закрита вкладка, обрив мережі після згоди (обмін продовжується з тим самим кодом, і
  після повороту), смерть процесу, прострочений код, хаб без звʼязку.
- **Для B5 (рішення Романа, `bac9d7e`; реліз є: v1.23.0).** Хаб пропускає `cross-site` на `/connect-app` з `Referer:
  android-app://<applicationId>`, якщо задано `android:` у `FH_APP_BUNDLES` і `FH_APP_ANDROID_CERT_DIGESTS`. Відбитки
  вмикають атестацію, яку робить T9.3.
  Chrome ставить його лише з `Intent.EXTRA_REFERRER` або `CustomTabsSession`, тож вкладка App connect передає
  `EXTRA_REFERRER`; інші вкладки — ні, бо чужий редирект його зберігає. Заміри — PLAN, «B3. App connect».
- **Залежності:** T1.8. **Етап:** E9. **Оцінка:** 6 год.

### T9.2 Перевірка Chrome на справжньому хабі (після T9.3)
- **Бриф.**
  - Для `/join`: тестовий хаб із `FH_APP_ATTEST_APP_IDS=none`.
  - Для `/connect-app`: хаб від v1.23.0 (B5), без `none`, з `applicationId` збірки у `FH_APP_BUNDLES` (для debug
    `android:com.devxpro.familyhub.debug`) і відбитком її підпису у `FH_APP_ANDROID_CERT_DIGESTS`. `FH_APP_SCHEME` за замовчуванням уже `familyhub`;
    `FH_APP_CONNECT` не має бути `off`.
  - У Chrome на емуляторі це вже перевірено в T9.1: `/connect-app` хаб не віддає (**B5**), `/join` працює, код Chrome передає.
    На хабі v1.23.0 `/connect-app` відкривається (T9.3). Лишаються справжній телефон і другий браузер.
  - Перевір, що Custom Tab отримує `/connect-app` за `Referer: android-app://<applicationId>/` (Chrome додає слеш), а без
    нього чи з іншим пакетом хаб і далі відповідає 403. Другий браузер може слати інші заголовки: запиши, які.
  - Перевір, що Chrome передає `familyhub://connect` після `fetch` (`gk:ui/src/lib/appconnect.ts:45-47`).
- **Критерії.**
  - Звіт із результатом на Chrome і ще одному браузері за замовчуванням.
  - Якщо не працює — картка-блокер із точною причиною.
- **Залежності:** T9.1; для `/connect-app` ще T9.3. **Етап:** E9. **Оцінка:** 2 год.

### T9.3 Атестація Android
- **Бриф.**
  - Ключ Keystore з `setAttestationChallenge(SHA-256(clientData))` за рядком `mcp-gatekeeper-app-connect-v1` (`gk:docs/NATIVE.md`, «App Attest»).
  - Ланцюжок сертифікатів передаємо в обмін за форматом, який зафіксувало серверне виправлення B3:
    `attestation_format: "android-key"` і `certificate_chain` (`gk:docs/NATIVE.md`, «Android Key Attestation»,
    з v0.11.0).
  - Посилання на хабі з атестацією застосунок погашає сам, а не через `/join`: сторінка використала б його до перевірки
    атестації, а телефон, якому хаб відмовив, має лише посилання.
- **Критерії.** Хаб із виправленням B3 приймає обмін з Android-атестацією, а підроблений пакет відхиляє.
- **Перевірено (27.12.2026).** Код gatekeeper v0.13.0 приймає тіло обміну застосунку з ланцюжком справжнього Pixel 9 Pro і
  відхиляє інший пакет та інший підпис (`vectors/README.md`, «App connect attestation»). На хабі v1.23.0 з емулятора
  `/connect-app` відкривається, програмний ключ хаб відхиляє, застосунок каже підключитися за посиланням.
- **Лишилося: справжній телефон** із заблокованим завантажувачем, хаб від v1.23.0, debug-збірка.
  1. На тестовому хабі, не на сімейному (кожна платформа в `FH_APP_BUNDLES` буває один раз), задай:
     - `FH_APP_BUNDLES=ios:com.devxpro.familyhub,watchos:com.devxpro.familyhub.watchkitapp,android:com.devxpro.familyhub.debug`;
     - `FH_APP_ANDROID_CERT_DIGESTS=<SHA-256 debug-сертифіката>`: `apksigner verify --print-certs app-debug.apk`;
     - `FH_APP_ATTEST_APP_IDS` не задавай (з `none` хаб не стартує), `FH_APP_CONNECT` і `FH_APP_SCHEME` лиши типовими.
  2. У журналі хаба має бути `Google's attestation status list loaded`.
  3. У застосунку: «У мене вже є обліковий запис», адреса хаба, «Увійти через вебсайт хаба», ключ допуску на сторінці, «Підключити».
  4. Успіх: застосунок відкрив сім'ю, у журналі `an app connect attestation was accepted` з `format=android-key`.
  5. Чужий підпис: зміни одну цифру відбитка, перезапусти хаб, перевстанов застосунок і повтори — відмова, у журналі `check=app`.
- **Залежності:** T9.1, B3 (знято у v1.23.0). **Етап:** E9.
  **Оцінка:** 8 год.

---

## E10. Еталон після v1.16.0

Картки, яких не було в E0–E9: еталон отримав ці функції вже після плану.

### T10.1 «All in one»: один конектор на всі служби
- **Бриф.**
  - `GET` і `PUT /api/account/bundle` (`fh:docs/CONTRACT.md`, «The bundle»; `fh:internal/admin/bundle.go`).
  - Рядок під списком служб, коли їх щонайменше дві; сторінка з перемикачем кожної служби, позначка «new», зауваження про
    служби, підключені ще й окремо; адреса, ChatGPT (з кроком про назву) і Claude; підключення конектора.
  - Порт `fh:ios/FamilyHub/UI/Services/BundleView.swift`, `ServicesModel.swift`, `fh:ios/HubKit/Sources/HubKit/Fakes/FakeHubBundle.swift`.
- **Критерії.**
  - Перемикач міняється лише після відповіді хаба; додати службу — зі step-up, прибрати — без нього.
  - Служба, прибрана на іншому пристрої, не повертається після зміни на цьому.
  - Хаб без маршруту (до v1.17.0) рядка не має.
- **Залежності:** ERG-G05V3. **Етап:** E10.

### T10.2 Вкладки модулів: сторінки рядків і розділів, люди, значки
- **Бриф.**
  - `fh:docs/CONTRACT.md`, «Tabs»: `lead`, `people`, `page`, `tap`, `preview`, `icon` дії; `GET …/modules/{id}/tab/page`, 404
    `gone`; discovery `tab_pages`.
  - Порт `fh:ios/FamilyHub/UI/ModuleTabs/` (`RowPageView.swift`, `SectionPageView.swift`, `TabLeadViews.swift`, `PeopleViews.swift`).
- **Критерії.** Перенесено кейси `TabRedesignTests`, `TabPolishTests`, `TabRedesignAppTests`, `TabPolishAppTests`; сторінки
  переживають поворот і смерть процесу; `AccessibilityTest` без зауважень.
- **Залежності:** ERG-G05V3. **Етап:** E10.

### T10.3 FakeHub без російських слів
- **Бриф.** Дані мок-хаба (`FakeHubSeed.kt`, `FakeCatalog.kt`) перенесено з вебмоків еталона російською, і вони
  потрапляють у release-збірку. Російської в застосунку немає (рішення власника 15.12.2026): замінити на англійські, оновити
  тести й знімки.
- **Критерії.** У `:fakehub` і тестах немає російських слів, крім випадків, де перевіряється саме кирилиця.
- **Залежності:** T10.1, T10.2 (торкається майже кожного екранного тесту). **Етап:** E10.

### T10.4 Еталон v1.22.0 і нові елементи вкладок
- **Бриф.** Рядки, іконки, вектори й CI на v1.22.0 і gatekeeper v0.12.1. Вкладки: картка уваги, пошук у розділі, дії `copy` і
  `url`, блоки `qr` і `steps`, моноширинні факти, іконки типів файлів (`fh:docs/CONTRACT.md`, «Tabs»; `fh:pkg/contract/tab.go`).
  Дія `live` розпізнається й не надсилається: її екран — T10.5.
- **Критерії.** Job `reference` зелений на нових тегах; перенесено кейси `fh:pkg/contract/tab_elements_test.go` і
  `fh:ios/FamilyHubTests/ModuleTabs/TabElementsAppTests.swift`, які стосуються клієнта й цієї картки. Що змінилося в
  еталоні: [android/etalon-v1.22.0.md](android/etalon-v1.22.0.md).
- **Залежності:** T10.2. **Етап:** E10.

### T10.5 Живий перегляд сеансу модуля
- **Бриф.** `fh:docs/CONTRACT.md`, «Live sessions»; `fh:ios/HubKit/Sources/HubKit/Live/`. Екран на весь дисплей: кадри з
  WebSocket, перегляд і керування, масштаб, кінець сеансу з причиною, «Dark screen», а з v1.22.0 — адресний рядок,
  вставлення, кільця дотиків і повідомлення модуля.
- **Критерії.** Перенесено кейси Swift-тестів `Live`; `LiveScenarios` проходять на емуляторі; у логах, файлах і списку
  застосунків немає ні кадрів, ні набраного.
- **Лишилося.** Сеанс зі справжнім модулем «Браузер» (Chromium у його робітнику) ще не перевірено. Відкриття з пушу
  зроблено в T7.4.
- **Залежності:** T10.4. **Етап:** E10.

### T10.6 Тунелі
- **Бриф.** «Family internet» власника й «Hub tunnel» адміністратора: `fh:docs/DESIGN.md` 8.12, `fh:docs/SECURITY.md`
  («Tunnels»), `fh:ios/HubKit/Sources/HubKit/Models/TunnelModels.swift`. Профіль — файлом або QR, ключі назад не читаються.
- **Критерії.** Перенесено кейси Swift-тестів тунелів; профіль не потрапляє в логи, буфер і знімок.
- **Зроблено.** Обидва екрани з v1.23.0: стан і перевірка, профіль (файл, QR, заміна, видалення), модулі й «Block if it drops»,
  події, зламані тунелі сімей. Рядок входу показуємо, лише коли хаб відповів на `GET` тунелю. Файл профілю читаємо до 8 КіБ
  (межа хаба). Step-up — там, де його вимагає контракт: завантаження й видалення профілю, зламаний тунель сім'ї,
  доступ модуля до домашньої мережі. Сканер профілю під `FLAG_SECURE`. Тунелі є в `:fakehub` і в демо.
- **Лишилося.** Перевірити зі справжнім хабом, у якого є deployer і тунель, і відсканувати справжній QR камерою телефона.
- **Залежності:** T10.4. **Етап:** E10.

### T10.7 Сеанси модуля з робітниками
- **Бриф.** Розділ на сторінці модуля в адмінці: хто й відколи, зупинити, межа кількості
  (`fh:ios/HubKit/Sources/HubKit/Models/WorkerModels.swift`, `fh:ios/FamilyHub/UI/Admin/AdminWorkers.swift`).
- **Критерії.** Перенесено кейси Swift-тестів; зупинка й зміна межі — зі step-up.
- **Залежності:** T10.4. **Етап:** E10.
- **Стан.** Зроблено за family-hub v1.23.0. Дії «утримати» в адміністратора немає: утримання ставить сам модуль
  (`workers.hold`, `fh:docs/CONTRACT.md`, «Workers»), застосунок лише пише, до котрої години.

### T10.8 Сканер QR у формі модуля
- **Бриф.** Поле з `scan: qr` (`fh:docs/CONTRACT.md`, «Scan and pins»; `fh:docs/DESIGN.md` 8.9;
  `fh:ios/FamilyHub/UI/ModuleTabs/ScanFormView.swift`): кнопка сканера в полі. Форма, де таке поле єдине й обов'язкове,
  відкривається одразу на камері, а розпізнаний код надсилається сам. Сканер той самий, що на онбордингу; рядки
  `ios_tabs_field_scan_*` уже є. `pins: receiver` зроблено у T8.4; там же простий сканер коду пари
  (`ConfirmScanDialog`), який варто замінити цим.
- **Критерії.** Без дозволу на камеру і з TalkBack форма відкривається на полі; відмова модуля показується над камерою, і
  сканування триває.
- **Залежності:** T10.2. **Етап:** E10.
- **Зроблено** (еталон v1.23.0). `ModuleForm.scanLayoutField` у `:hubkit`; стан камери форми в `ModuleFormModel`; екран і
  сканер поля в `ui/tabs/FormScan.kt`. Кнопка є в кожному полі зі `scan: qr`, крім форми з одним таким полем: там замість
  неї посилання під полем. Той самий код, поки він у кадрі, вдруге не надсилається. Код із поля
  `pins: receiver` зберігається для аркуша пари (T8.4).
- **Лишилося.** Для `pins: receiver` сканер надсилає будь-який QR як є: немає підказки «це не той код», групування по
  чотири, лічильника й «Вставити» (`ScanFormView.swift`). `ConfirmScanDialog` ще не замінено цим сканером.

### T10.9 Перенесення логінів в інший застосунок (`export`)
- **Бриф.** Дія вкладки `export` (`fh:docs/CONTRACT.md`, «Exports»). На iPhone це Credential Exchange; чи є в Android
  системний відповідник, з'ясувати спершу. До того дія йде на модуль, і він просить оновити застосунок.
- **Залежності:** T8.4, T8.5. **Етап:** E10.

### T10.10 Назва служби за її вкладкою
- **Бриф.** З v1.18.0 модуль із вкладкою скрізь зветься, як вкладка мовою людини (`displayName` у
  `fh:ios/HubKit/Sources/HubKit/Models/ModuleModels.swift`): картка служби, «All in one», сповіщення. Конектор Claude —
  назвою з маніфесту.
- **Залежності:** T10.4. **Етап:** E10.
- **Зроблено.** Одна функція назви в `:hubkit` (`moduleDisplayName`, `AccountModule.displayName`,
  `AdminModule.displayName`); адмінка читає `title` модуля. Назву з маніфесту лишають конектор Claude (і назва зв'язки
  в листі ChatGPT) та план встановлення й оновлення (заголовок, кнопка, дозволи), як на iOS і вебі. Назву в пуші дає
  хаб, застосунок її не міняє. Сторінки тунелів і робітників (T10.6, T10.7) мають брати назву тими ж функціями.
