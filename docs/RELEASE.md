# Реліз у Google Play

Як зібрати підписаний AAB і викласти його у внутрішнє тестування. Команди збірки, підпис і перелік дозволів нижче
перевірено на збірці; кроки в Play Console описано за довідкою Google, у самій консолі їх ще не проходили.

## Перед першим завантаженням (один раз)

1. **Постійний `applicationId`** (PLAN, D1). Заміни `fh.applicationId` у `gradle.properties`. Play фіксує його з першим
   завантаженим файлом, змінити потім не можна; теперішнє `com.example.familyhub` Play не прийме.
2. **Ключ завантаження.** Команда питає пароль сама, у чат і в історію команд він не потрапляє:

   ```sh
   mkdir -p ~/keys && keytool -genkeypair -keystore ~/keys/familyhub-upload.jks -alias upload -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Family Hub"
   ```

   Збережи файл і пароль у менеджері паролів. Це лише ключ завантаження: ключ підпису додатка створює й тримає
   Google (Play App Signing), а загублений ключ завантаження можна скинути в консолі.
3. **`keystore.properties`** у корені того checkout, з якого збираєш (файл у `.gitignore`):

   ```properties
   storeFile=/Users/<ім'я>/keys/familyhub-upload.jks
   storePassword=…
   keyAlias=upload
   keyPassword=…
   ```

   `storeFile` — абсолютний шлях або шлях від кореня репозиторію, `~` не розкривається. `keytool` робить PKCS12, тому
   `keyPassword` той самий, що `storePassword`. Без цього файлу release збирається непідписаним, решта збірок працює як
   завжди; файл без якогось із чотирьох полів зупиняє збірку з назвою поля.

## Кожен реліз

1. Збільш `versionCode` (Play не прийме вдруге той самий) і, за потреби, `versionName` в `app/build.gradle.kts`.
2. `./gradlew check bundleRelease`. AAB — `app/build/outputs/bundle/release/app-release.aab`; mapping R8 уже всередині,
   тож Play сам розшифровує стеки падінь.
3. Перевір підпис: `jarsigner -verify app/build/outputs/bundle/release/app-release.aab` має сказати `jar verified`.
4. **Пройди release-збірку руками** (нижче). `check` ганяє debug без R8, тому того, що ламає R8, не бачить: сканер QR
   падав лише в release.
5. Play Console → Testing → Internal testing → Create new release → завантаж AAB.

### Ручна перевірка release-збірки

`./gradlew :app:packageReleaseUniversalApk` робить з AAB підписаний APK
`app/build/outputs/apk_from_bundle/release/app-release-universal.apk`; постав його `adb -s <serial> install -r`.

1. У вебі хаба (назви з англійської версії): Family → Passkeys → Connect a device. У додатку зіскануй QR камерою, підтвердь блокуванням екрана,
   дійди до вкладок.
2. У вебі, Family → Where you're signed in: сеанс називається «Family Hub AI on <модель>».
3. Закрий додаток повністю й відкрий знову; вийди і ввійди ключем.
4. Відкрий вкладки Сім'я й Адмін, з екрана привітання — демо.

## R8

Власне правило одне, в `app/proguard-rules.pro`: конструктори registrar-ів ML Kit. AGP 9 вмикає суворі keep-правила, за
яких `-keep class X` уже не зберігає конструктор без аргументів, а правило самої бібліотеки написане до цього.
kotlinx.serialization, OkHttp і Tink мають свої правила в артефактах. Серіалізатор, який шукають рефлексією
(`serializer<T>()` чи `serializer(type)` для типу, відомого лише під час роботи), потребує окремої перевірки в release.

## Play Console: внутрішнє тестування

- Тестувальники — список email Google-акаунтів, до 100 на додаток.
- Внутрішній тест можна почати до заповнення картки додатка, а форма Data safety для додатка лише з внутрішнім треком не
  потрібна (https://support.google.com/googleplay/android-developer/answer/9845334,
  https://support.google.com/googleplay/android-developer/answer/10787469). Усе нижче потрібне від закритого тестування.

### Data safety: чернетка відповідей

Що є насправді:

- Сам додаток ходить у мережу лише до хабів, які людина додала, і лише по HTTPS. Реклами, Firebase і звітів про падіння
  немає.
- ML Kit (сканер QR) має два канали метрик для Google
  (https://developers.google.com/ml-kit/android-data-disclosure):
  - **datatransport — вимкнено.** З маніфесту прибрано `TransportBackendDiscovery`, без якого бібліотека не знає, куди
    слати, і відкидає подію. На емуляторі: 0 подій у черзі, без цієї правки — 6 і два завдання на відправку. Тримає
    `ManifestPrivacyTest`.
  - **Google Play services — лишається.** Коли відкрито сканер, ML Kit передає службі телеметрії Play services
    (`com.google.android.gms.common.telemetry.service`) код методу, код результату й час виклику. Підключення видно в
    `dumpsys activity services`; чи відправляє це Play services далі, не перевірено. Маніфестом це не вимикається.
- **Відкрите рішення.** «Аналітики немає» стане правдою лише без ML Kit; замінити його може декодер ZXing, який уже є в
  залежностях для малювання QR. Доки ML Kit лишається, метрики треба вказати у формі (таблиця нижче).
- Кадри камери розпізнаються на пристрої й нікуди не йдуть.
- На хаб ідуть: імена людей і сім'ї, відкриті ключі входу й токен сесії, значення форм модулів, модель пристрою і версія
  Android (`User-Agent`).

| Питання | Відповідь | Чому |
|---|---|---|
| Чи збирає додаток дані | Так | Google називає збором будь-яку передачу з пристрою, байдуже, чий сервер. Про сервер, який людина обрала сама, довідка окремо не каже, тож відповідаємо обережно |
| Які | Name; User IDs; Other user-generated content (значення форм модулів). Поки є ML Kit — ще Diagnostics | Список вище |
| Чи передає третім сторонам | Дані людини — ні. Поки є ML Kit, для Diagnostics вирішити окремо | Дані людини йдуть лише на обраний нею хаб; метрики ML Kit отримує Google |
| Навіщо | App functionality, Account management. Для Diagnostics — Analytics | Метрики ML Kit потрібні Google, не нам |
| Чи шифрується в дорозі | Так | Лише HTTPS |
| Чи можна видалити дані | Залежить від ERG-47GNH, див. нижче | |

### Видалення акаунта

Додаток створює акаунти (посилання-запрошення), тому Play вимагає і видалення в додатку, і вебпосилання для запиту на
видалення (https://support.google.com/googleplay/android-developer/answer/13327111).

- У додатку власник уже видаляє всю сім'ю. Людина сама себе — ще ні: це ERG-47GNH, без неї відповідь неповна.
- Вебпосилання одне на додаток, а хабів багато й вони чужі. Потрібна публічна сторінка з поясненням, як видалити акаунт
  на своєму хабі. Її адресу, як і політику приватності та підтримку, вирішує ERG-92W10.

### Доступ для рецензента

Увесь додаток за входом, тож у «App access» пишемо інструкцію: на екрані привітання — «Try the demo», хаб і пароль не
потрібні. Якщо Google захоче справжній вхід — окремий тестовий хаб без справжніх даних, із `FH_OPERATOR_LINKS=on` і
`FH_APP_CONNECT=off` (`fh:docs/INSTALL.md`, «The iPhone app»).
