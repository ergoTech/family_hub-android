# Реліз у Google Play

Як зібрати підписаний AAB і викласти його у внутрішнє тестування. Команди збірки, підпис і перелік дозволів нижче
перевірено на збірці; кроки в Play Console описано за довідкою Google, у самій консолі їх ще не проходили.

## Перед першим завантаженням (один раз)

1. **`applicationId`** — `com.devxpro.familyhub`, остаточний (PLAN, D1; рішення власника 27.12.2026), уже стоїть у
   `gradle.properties`. Play фіксує його з першим завантаженим файлом, змінити потім не можна.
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
4. **`app/google-services.json`** — налаштування Firebase для пушів (файл у `.gitignore`), з Firebase Console, проєкт
   застосунку. Без нього збірка проходить, але застосунок пушів не отримує.
5. **Публічні сторінки.** Впиши адреси політики приватності й підтримки в `gradle.properties`: `fh.privacyUrl` і
   `fh.supportUrl`, лише `https://`. Вони з'являться на вкладці Family, розділ «About»; порожня адреса — рядка немає. Play
   вимагає політику приватності і в картці додатка, і всередині нього
   (https://support.google.com/googleplay/android-developer/answer/10144311).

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
5. Дзвінок: у вебі хаба, «Notifications and calls», «Test call» біля цього телефона, екран заблоковано. Телефон дзвонить, після
   відповіді читає текст уголос.

## R8

Власних правил у `app/proguard-rules.pro` немає: вистачає правил із самих бібліотек.
kotlinx.serialization, OkHttp і Tink мають свої правила в артефактах. Серіалізатор, який шукають рефлексією
(`serializer<T>()` чи `serializer(type)` для типу, відомого лише під час роботи), потребує окремої перевірки в release.

## Play Console: внутрішнє тестування

- Тестувальники — список email Google-акаунтів, до 100 на додаток.
- Внутрішній тест можна почати до заповнення картки додатка, а форма Data safety для додатка лише з внутрішнім треком не
  потрібна (https://support.google.com/googleplay/android-developer/answer/9845334,
  https://support.google.com/googleplay/android-developer/answer/10787469). Усе нижче потрібне від закритого тестування.

### Data safety: чернетка відповідей

Що є насправді:

- Сам додаток ходить у мережу лише до хабів, які людина додала, і лише по HTTPS. Реклами, аналітики й звітів про падіння
  немає.
- **Firebase Cloud Messaging** (пуші). Коли людина ввійшла на хаб, що вміє слати на Android, Google отримує запит на
  push-токен (ідентифікатор інсталяції Firebase), а потім самі пуші: токен, час і запечатані байти, без тексту
  (`fh:docs/PUSH.md`, «Threats»). До такого хаба токена не просимо. Firebase Analytics у застосунку немає, експорт метрик доставки
  вимкнено в маніфесті; тримає `ManifestPrivacyTest`. Що Google збирає в Messaging і Installations —
  https://firebase.google.com/docs/android/play-data-disclosure.
- Сканер QR — CameraX і декодер ZXing, обидва працюють у застосунку й самі нікуди нічого не шлють. ML Kit прибрано:
  він передавав службі телеметрії Google Play services код методу, результат і час виклику, і маніфестом це не
  вимикалося. Тому Diagnostics у формі немає.
- Бібліотеку datatransport приносить Firebase Messaging. З маніфесту прибрано `TransportBackendDiscovery`, без якого
  вона не знає, куди слати події, і відкидає їх; тримає `ManifestPrivacyTest`.
- Кадри камери розпізнаються на пристрої й нікуди не йдуть.
- На хаб ідуть: імена людей і сім'ї, відкриті ключі входу й токен сесії, значення форм модулів, модель пристрою і версія
  Android (`User-Agent`).
- Живий екран модуля показує чужу вебсторінку: кадри йдуть із хаба, а дотики, набраний і вставлений текст та адреси — на
  хаб. На телефоні нічого з цього не лишається: ні у файлах, ні в логах, ні на знімку у списку застосунків.

| Питання | Відповідь | Чому |
|---|---|---|
| Чи збирає додаток дані | Так | Google називає збором будь-яку передачу з пристрою, байдуже, чий сервер. Про сервер, який людина обрала сама, довідка окремо не каже, тож відповідаємо обережно |
| Які | Name; User IDs; Device or other IDs (push-токен); Other user-generated content (значення форм модулів, набране на живому екрані) | Список вище |
| Чи передає третім сторонам | Ні | Дані людини йдуть лише на обраний нею хаб |
| Навіщо | App functionality, Account management | Аналітики в додатку немає |
| Чи шифрується в дорозі | Так | Лише HTTPS |
| Чи можна видалити дані | Так | Людина видаляє власний акаунт, власник — усю сім'ю; обидва в додатку, див. нижче |

### Дзвінки: що оголосити в App content

Play Console → Monitor and improve → App content. Подає власник. Тексти нижче — англійською, їх можна вставити як є.
Довідка: https://support.google.com/googleplay/android-developer/answer/13392821 (звірено 2027-01-01; точних назв полів
форми вона не наводить).

**Foreground service, тип `phoneCall`** (`familyhub.app.calls.CallService`, разом із `MANAGE_OWN_CALLS`). Use case —
«Calling: Cellular/VoiP/Telecom APIs».

- Що робить функція:

  > Family Hub is the client of a family's own self-hosted hub. A service on that hub can call a family member, for
  > example to read a reminder aloud. A high-priority push starts an incoming call, shown with Core-Telecom and a
  > CallStyle notification; the person answers or declines, and after an answer the app reads the call's text aloud. The
  > foreground service of type phoneCall runs only from the ring to the end of that call.

- Що буде, якщо систему змусити відкласти чи перервати:

  > If the service does not start at once, the phone does not ring when the call is made and the person misses a
  > time-bound reminder. If it is interrupted, the ringing or the reading stops in the middle and the hub's service may
  > not learn whether the call was answered. The work cannot be deferred or restarted later: the call has a deadline.

**`USE_FULL_SCREEN_INTENT`**: екран дзвінка поверх заблокованого. Обґрунтування:

> The app receives incoming voice calls from the family's hub. The full-screen intent shows the incoming call screen
> over the lock screen, with Answer and Decline, as a phone call does. It is used for nothing else.

З Android 14 Play сам дає дозвіл лише застосункам, основна функція яких — дзвінки чи будильники. Family Hub — не лише
дзвонилка, тож Google може в цьому відмовити. Тоді дзвінок показується сповіщенням з кнопками, а на сторінці
«Notifications and calls» є рядок «Calls don’t light up the screen», який відкриває системний дозвіл.

**Відео** (одне, для декларації foreground service). Потрібні справжній телефон, реліз- або debug-збірка з
`google-services.json` і хаб, що каже `"fcm": true` у discovery та називає `android:com.devxpro.familyhub` (для debug —
`….debug`) у `FH_APP_BUNDLES`. Демо дзвонити не вміє. Тестів — не більше 5 за 10 хвилин. Сценарій:

1. Запис екрана телефона. Відкрити застосунок, вкладка Family → «Notifications and calls».
2. На картці «This device» натиснути «Test call», побачити «Test call on its way».
3. Одразу заблокувати телефон. Дочекатися дзвінка на весь екран.
4. Натиснути «Answer», дати застосунку прочитати текст уголос (звук має бути в записі; якщо запис екрана не пише
   звук динаміка, зняти другим телефоном).
5. Показати кінець дзвінка й зникнення сповіщення.

Відео викласти за посиланням, яке відкривається без входу (наприклад, YouTube «unlisted»).

- `BLUETOOTH_CONNECT` і `MODIFY_AUDIO_SETTINGS`, які приносить core-telecom, з маніфесту прибрано; тримає
  `ManifestPrivacyTest`.
- Озвучує рушій мовлення, вибраний у системі (`TextToSpeech`): він отримує текст дзвінка. Якщо голос
  рушія для цієї мови потребує мережі, застосунок бере інший, що працює на телефоні; коли такого немає, текст може піти в
  мережу рушія.

### Видалення акаунта

Додаток створює акаунти (посилання-запрошення), тому Play вимагає і видалення в додатку, і вебпосилання для запиту на
видалення (https://support.google.com/googleplay/android-developer/answer/13327111).

- У додатку: вкладка Family → «Delete my account» — людина видаляє власний акаунт, «Delete everything» — власник видаляє
  всю сім'ю. Єдиний власник сім'ї і адміністратор хаба видалити лише себе не можуть, це правило хаба; сторінка каже чому
  й що робити. Хаб, старіший за family-hub v1.14.0, видаляти себе не вміє, і рядка там немає.
- Що лишається на хабі після «Delete my account» (`fh:docs/SECURITY.md`, «A person leaves»); це має бути і в політиці
  приватності, і на сторінці про видалення, бо Play вимагає казати, які дані й скільки зберігаються:
  - журнал сім'ї до 400 днів: запис про вихід з іменем, роллю й IP-адресою та попередні записи цієї людини;
  - завершені сповіщення — 7 днів;
  - дані модулів, які не вміють забувати одну людину (без `person_delete` у маніфесті), — доки існує сім'я;
  - запрошення, які людина встигла створити, — доки їх не використають або не мине їхній термін.
- Вебпосилання одне на додаток, а хабів багато й вони чужі. Потрібна публічна сторінка з поясненням, як видалити акаунт
  на своєму хабі. Її адресу обирає власник і вказує лише в Play Console: у додаток вона не вбудовується. Адреси політики
  приватності й підтримки — у `gradle.properties`, крок 5 у «Перед першим завантаженням».

### Доступ для рецензента

Увесь додаток за входом, тож у «App access» пишемо інструкцію: на екрані привітання — «Try the demo», хаб і пароль не
потрібні. Якщо Google захоче справжній вхід — окремий тестовий хаб без справжніх даних, із `FH_OPERATOR_LINKS=on` і
`FH_APP_CONNECT=off` (`fh:docs/INSTALL.md`, «The iPhone app»).
