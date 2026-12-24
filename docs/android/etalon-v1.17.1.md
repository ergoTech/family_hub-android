# Еталон: що змінилося з v1.16.0 до v1.17.1

Звірено 2026-12-24. Попередня звірка — [etalon-v1.16.0.md](etalon-v1.16.0.md).

| Репозиторій | Було | Стало |
|---|---|---|
| `fh:` devXpro/family-hub | v1.16.0 (`dccaee4`), iPhone-додаток 1.0.1 | v1.17.1 (`bce1f7f`), iPhone-додаток 1.1.0 |
| `gk:` devXpro/mcp-gatekeeper | v0.10.1 (`020cb7a`) | v0.11.0 (`46f9b5d`), версія з `fh:go.mod` |

Увечері 2026-12-24 вийшов family-hub v1.18.0 (`8d148be`) з gatekeeper v0.12.0. Що там для Android — окремий розділ нижче;
рядки, вектори й CI цього репозиторію на нього не переведено.

## Висновок

- **Застосунок працює на справжньому хабі v1.17.1.** Перевірено на локальному хабі, зібраному з тега (MongoDB, TLS, два
  зразкові модулі, емулятор API 30): підключення пристрою посиланням і QR, запрошення нової людини, вхід ключем після
  виходу, вкладка модуля й форма із запечатаним полем, увімкнення й видимість модуля, закріплення вкладки, робота без
  мережі й запуск зі знімка, «All in one», «Delete my account», «Delete everything» з двома сім'ями на одному телефоні,
  сторінки рядків і розділів модуля.
- **Go обох нових тегів приймає вектори застосунку:** sealed, confirm, `trust`, пуш, автентифікатор.
- **Блокери B1, B2 і B3 лишилися.** Стан — у кінці документа.

## Що змінилося для застосунку

| Що змінилося | Де | Висновок для Android |
|---|---|---|
| Конектор «All in one» (`/mcp/all`): `GET` і `PUT /api/account/bundle`, картка в «Службах», крок з назвою в аркуші ChatGPT | `fh:docs/CONTRACT.md` («The bundle»), `fh:internal/admin/bundle.go`, `fh:internal/bundle/selection.go`, `fh:ios/FamilyHub/UI/Services/BundleView.swift` | Нова картка T10.1 |
| Журнал: `bundle.update`, `bundle.left_out`, `module.tools.added` | `fh:docs/SECURITY.md`, `fh:ios/FamilyHub/Resources/*.xcstrings` | ERG-G05V3 |
| Рядки: 14 нових у `Services.xcstrings` («All in one»), 3 у `Family.xcstrings` (журнал); старі тексти не змінилися | `fh:ios/FamilyHub/Resources/` | ERG-G05V3 |
| Адреса конектора переноситься за одним правилом | `fh:ios/FamilyHub/UI/Services/ChatGPTSheet.swift` (`breakableAddress`) | ERG-G05V3 |
| Обмін App connect приймає Android Key Attestation, у discovery — `android_key_attestation` | `gk:docs/NATIVE.md`, `gk:auth/androidattest.go` | Хаб v1.17.1 цього не вмикає (`fh:internal/gatekeeper/authconfig.go`), див. B3 |
| Поле маніфесту `namespace` додали у v1.17.0 і прибрали у v1.17.1; `all` — зарезервований id модуля | `fh:docs/CONTRACT.md` | Застосунку не стосується |

**Не змінилися:** контракт вкладок і форм, `docs/PUSH.md`, канонічні вектори й список іконок вкладок (він виріс ще у
v1.16.0, у цей репозиторій потрапляє з ERG-G05V3).

## Помічено в еталоні

На Android це вже зроблено інакше; у family-hub нічого не заводили.

- **Подвоєні лапки в iPhone-додатку.** Шість рядків (`admin.family.created`, `admin.family.deleted`,
  `admin.family.share_text`, `stepup.action.family_delete`, `connect.site.revoke.confirm`, `connect.site.revoked`) застосунок
  заповнює назвою вже в лапках, а переклади українською, німецькою, польською, нідерландською й китайською мають свої:
  «Сім’ю ««Petrenko»» створено».
- **«All in one» на iPhone шле список з екрана** (`fh:ios/FamilyHub/UI/Services/ServicesModel.swift`, `writeBundle`): служба, яку
  тим часом прибрали на іншому пристрої, повертається.
- **Після видалення себе або сім'ї iPhone забуває всі ключі хаба на пристрої** (`fh:ios/FamilyHub/Model/AppModel.swift`,
  `env.forgetKeys`), також ключі інших людей, які входили на ньому в той самий хаб.

## v1.18.0

Порівняно лише контракти й каталоги (206 нових рядків, 150 із них про тунелі). Для Android нічого не розблоковано: реєстрація пристрою й далі приймає лише
`ios` і `watchos` (`fh:internal/notify/devices.go:267`).

| Що нового | Де | Що це для Android |
|---|---|---|
| Живий перегляд: людина бачить екран сеансу модуля й може взяти керування; `live` у discovery, у дії вкладки, у відповіді й у пуші | `fh:docs/CONTRACT.md` («Live sessions»), `fh:ios/HubKit/Sources/HubKit/Live/` | Новий екран на весь дисплей, WebSocket. T10.5 |
| Нові елементи вкладок: картка уваги, пошук у розділі, дії `copy`, `url`, `live`, блоки `qr` і `steps`, моноширинні факти, іконки типів файлів | `fh:docs/CONTRACT.md` («Tabs»), `fh:pkg/contract/tab.go` | Старі клієнти їх пропускають. T10.4 |
| Тунелі: «Family internet» власника і «Hub tunnel» адміністратора | `fh:docs/SECURITY.md` («Tunnels»), `fh:docs/DESIGN.md` 8.12 | Дві нові сторінки. T10.6 |
| Сеанси модуля з робітниками в адмінці | `fh:docs/DESIGN.md`, `fh:ios/HubKit/Sources/HubKit/Models/WorkerModels.swift` | Розділ на сторінці модуля. T10.7 |

## Блокери станом на 2026-12-24

| Блокер | У v1.18.0 | Серверна робота |
|---|---|---|
| B1, пуші | `platform must be ios or watchos` | [family-hub #15](https://github.com/devXpro/family-hub/pull/15) відкрито, конфліктує |
| B2, ключі пристрою | лише `ios` | [family-hub #14](https://github.com/devXpro/family-hub/pull/14) відкрито, конфліктує |
| B3, App connect | gatekeeper уміє Android Key Attestation, хаб його не вмикає | Потрібна невелика зміна в хабі: налаштування `AndroidAttest` поруч із `AppAttest`. PR ще немає |
