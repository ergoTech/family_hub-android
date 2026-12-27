# Еталон: що змінилося з v1.17.1 до v1.22.0

Звірено 2026-12-27. Попередня звірка — [etalon-v1.17.1.md](etalon-v1.17.1.md).

| Репозиторій | Було | Стало |
|---|---|---|
| `fh:` devXpro/family-hub | v1.17.1 (`bce1f7f`), iPhone-додаток 1.1.0 | v1.22.0 (`56c8df2`), iPhone-додаток 1.4.0 |
| `gk:` devXpro/mcp-gatekeeper | v0.11.0 (`46f9b5d`) | v0.12.1 (`ea77424`), версія з `fh:go.mod` |

## Висновок

- **Хаб v1.22.0 приймає Android-телефони**, якщо його власник додав `android:<applicationId>` у `FH_APP_BUNDLES`: реєстрацію
  пристрою, ключі пристрою (B2) і пуші через FCM (B1). Без цього запису відповідь та сама, що й раніше, — `400 invalid`.
- **App connect для Android (B3) — у `main` хаба, не у v1.22.0**: `FH_APP_ANDROID_CERT_DIGESTS`, список відкликаних ключів
  Google, `/.well-known/assetlinks.json` (`f6c8270`). Там же gatekeeper v0.13.0. Чекає на наступний тег.
- **`gk:docs/NATIVE.md` не змінився.** У gatekeeper v0.12 — лише вебінтерфейс і `499` на скасований клієнтом запит.
- **Go обох тегів приймає вектори застосунку, крім одного.** Тест вектора підтверджень з v1.21.0 вимагає ще й схвалення
  `mint`, а це код T8.4. До нього наш файл перевіряє тест v1.20.1; `fh:pkg/contract/confirm` у v1.17.1 і v1.20.1 однаковий.

## Що змінилося для застосунку

| Що змінилося | Де | Картка |
|---|---|---|
| Елементи вкладок (v1.18.0): картка уваги, пошук у розділі, дії `copy` і `url`, блоки `qr` і `steps`, моноширинні факти, `phone`, іконки з кольорами типів файлів | `fh:docs/CONTRACT.md` («Tabs»), `fh:pkg/contract/tab.go` | T10.4, зроблено |
| Живий екран: `live` у discovery, у дії вкладки, у відповіді на дію й у пуші; WebSocket; з v1.19.0 стік і клавіатура, з v1.22.0 вставлення, адресний рядок, кільця натискань, повідомлення | `fh:docs/CONTRACT.md` («Live sessions»), `fh:ios/HubKit/Sources/HubKit/Live/` | T10.5. До неї застосунок пропонує вебсторінку `/live/<модуль>/<сеанс>` |
| Тунелі: «Family internet» і «Hub tunnel» | `fh:docs/SECURITY.md` («Tunnels»), `fh:docs/DESIGN.md` 8.12 | T10.6 |
| Сеанси модуля з робітниками; `workers` у `GET /api/admin/modules` (v1.18.1) каже, у кого їх питати | `fh:docs/CONTRACT.md` («Workers») | T10.7 |
| `mint`: телефон сам робить пароль і запечатує бандл; рішення `fh-confirm-decision/v2`, позначка `mint` у конверті, причина `rules`; `confirm_features: ["mint"]` | `fh:docs/CONTRACT.md` («Minting a bundle»), `fh:docs/snippets/generate-vector.json` | T8.4, після `trust` |
| `export`: дія вкладки, що переносить логіни в інший застосунок | `fh:docs/CONTRACT.md` («Exports») | T10.9. Android поки надсилає її як звичайну, і модуль просить оновити застосунок |
| Android у пушах: `fcm` у discovery, `fcm_token`, `quiet` і `collapse` у запечатаному JSON, тестовий дзвінок і сповіщення | `fh:docs/PUSH.md` («Android») | T7.3, T7.4 |
| `lang` у реєстрації пристрою: мова сповіщень самого хаба; сповіщення хаба без `module` | `fh:docs/PUSH.md` («Hub alerts») | T7.3, T7.4 |
| Сторінка «Resources» в адмінці, `GET /api/admin/alerts?kinds=all` | `fh:ios/FamilyHub/UI/Resources/` | Картки ще немає |
| Модуль із вкладкою скрізь зветься, як його вкладка; конектор Claude — як у маніфесті (v1.20.1) | `fh:ios/HubKit/Sources/HubKit/Models/ModuleModels.swift` (`displayName`) | T10.10 |

## Рядки, вектори, іконки

- **Рядки.** Разом 1247 ключів. Нові таблиці `Live`, `Tunnel` і `Resources` згенеровано; `Export` і `Credentials` —
  ні: це системний обмін логінами й автозаповнення iPhone. `confirm_otherdevice` і `ios_forms_prefill_other` більше не
  потребують власного тексту Android: еталон сам каже «пристрій». Три рядки `mint` ще називають iPhone; їхній текст для
  Android дасть T8.4.
- **Вектори.** Змінилися `confirm-vector.json` (лише нова частина `mint`), `push-vector.json` (четвертий випадок:
  сповіщення з `live`) і `tab-icons.json` (16 нових іконок, 9 із кольором). Решта ті самі побайтово.
- **Іконки** — lucide-react 1.73.0, як і у вебі хаба.

## Блокери станом на 2026-12-27

| Блокер | Стан | Що лишилося |
|---|---|---|
| B1, пуші | Знято у v1.22.0 ([family-hub #15](https://github.com/devXpro/family-hub/pull/15)) | Relay з Firebase-проєктом (`FH_PUSH_RELAY_ANDROID`) і T7.3–T7.6 |
| B2, ключі пристрою | Знято у v1.22.0 ([family-hub #14](https://github.com/devXpro/family-hub/pull/14)) | T8.4, T8.5 |
| B3, App connect | У `main` хаба, без тега | Тег хаба, відбиток ключа підпису, T9.3 |
| B5, `/connect-app` у Custom Tab | У `main` хаба (`bac9d7e`), без тега; діє лише з відбитками B3 | Те саме, що для B3 |

**Перш ніж власник хаба додасть `android:`**, усі iPhone цього хаба мають оновитися до Family Hub AI 1.4.0: старіші не
читають список пристроїв з Android-телефоном (`fh:docs/PUSH.md`, «Android»).
