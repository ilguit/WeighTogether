# #156 Комментарий к замерам питомцев — шаг 7: регрессионные тесты и полный прогон

Ветка: `issue-156-pet-measurement-comment`, worktree `C:\Projects\WeighTogether-issue-156`.
База шага 7: `2c57f0f4` (шаги 1–6). Основной checkout `C:\Projects\WeighTogether` не трогался.

Окружение прогонов:

- Gradle только с `-I "C:\Users\Alexander\AppData\Local\Temp\kapt-sqlite-tmp.init.gradle" --no-daemon --console=plain`, `ANDROID_HOME=C:\Users\Alexander\AppData\Local\Android\Sdk`.
- JVM: `:core:test`, `:app:testDebugUnitTest` (на чистом tracked-дереве, до правок шага 7).
- Эмулятор: AVD `pixel_-_api_33_0` (API 33, 1080×1920, density 420, локаль `ru-RU`). Старый процесс эмулятора был `unauthorized` — остановлен, AVD запущен заново в фоне (`-no-window -no-audio`).
- Физический Pixel 7 Pro (USB) в момент прогонов `Dozing`/заблокирован: все Compose-тесты на нём падают с `No compose hierarchies found` / Activity `STOPPED` — это состояние устройства, не регрессия. Поэтому инструментальные доказательства ниже — только эмулятор (`connectedDebugAndroidTest` на эмуляторе + точечные `adb shell am instrument` по `emulator-5554` с установленными APK).

## JVM-тесты

### `:core:test` — PASS

92 теста, 0 падений (7 классов: BodyCompositionCalculator 11, BreedCatalog 8, BreedReferenceSnapshot 18, CompositionReferenceInputs 9, MiScalePacketParser 13, WeightReferenceSnapshot 21, ReferenceClassifier 12). Прогон принудительный (`:core:cleanTest :core:test` вместе с app-юнитами).

### `:app:testDebugUnitTest` — ровно предсуществующая база, новых падений нет

1286 тестов, **24 падения** — в точности ожидаемая среда-база:

| Класс | Падения |
|---|---|
| `ProfilePhotoStoreTest` | 15 |
| `BackupPhotoImportTest` | 5 |
| `BirthDateFieldTest` | 2 |
| `PrivacyPolicyTest` | 1 |
| `MainViewModelPendingResolutionContractTest` | 1 |

Релевантные #156 классы — все зелёные:

| Класс | Тесты | Падения |
|---|---|---|
| `PetModelsTest` | 16 | 0 |
| `PetHistoryStateOwnerTest` | 42 | 0 |
| `PetWeightEditorValidationTest` | 6 | 0 |
| `ManualWeightStateOwnerTest` | 13 | 0 |
| `PetMeasurementCoordinatorTest` | 43 | 0 |
| `BackupJsonCodecTest` | 29 | 0 |
| `BackupImportServiceTest` | 56 | 0 |
| `BackupExportServiceTest` | 5 | 0 |
| `BackupArchiveCodecTest` | 7 | 0 |
| `ManualWeightTest` / `ManualWeightPresentationTest` | 5 / 4 | 0 |
| `HistoryIndicatorsTest` (unit/shared, включая новый кейс с комментарием) | 5 | 0 |

## Сборка и lint

- `:app:lintDebug` — **PASS** (BUILD SUCCESSFUL).
- `:app:assembleDebugAndroidTest` — **PASS** (androidTest APK собран).

## Инструментальные тесты (эмулятор API 33, ru-RU)

### Batch 1 (Gradle, миграция + репозитории): 49 тестов на каждое устройство

- `AppDatabaseMigrationTest` — все зелёные на обоих устройствах, включая
  `migrate21To22PreservesPetMeasurementsAndSetsCommentDefaultNull` (PASS ×2).
- `ManualWeightRepositoryTest` — зелёный.
- `PetRepositoryTest` — 2 падения на обоих устройствах (предсуществующие, код тестов не менялся в #156):
  1. `heightUpdatesPersistWithoutChangingWeightHistory` — `Instant.now()` с наносекундами против хранимого `epochSecond` (expected `…41.179414Z`, was `…41Z`).
  2. `measurementHistoryReactsToNewMeasurement` — гонка `UNDISPATCHED`-коллектора Room Flow: первая эмиссия приходит уже после вставки (expected `[]`, was `[measurement…]`).
  Оба исправлены в тестовом коде на этом шаге (см. ниже); новые тесты шага 1 (`petMeasurementsStoreEditAndClearCommentsWithoutEditingScaleRows`, `petMeasurementCommentValidationAndOwnershipAreEnforced`) в этом прогоне проходили.

### Batch 2 (Gradle, эмулятор): 27 тестов, 5 падений

- `ManualWeightScreenTest` — **все 11 зелёные** на эмуляторе в ru-RU, включая новые:
  `commentFieldShownAndValidatedForPetOwner`, `commentSavedWithinLimit`,
  `commentWithOuterSpacesWithinLimitKeepsSaveEnabled`, `commentLimitAndErrorShownWhenExceeding`.
- `PetMeasurementDialogUiTest` — новые тесты шага 4 зелёные:
  `resultCommentCounterUsesNormalizedLength`, `resultCommentFieldPassesTypedTextToDone`,
  `resultCommentTooLongShowsErrorAndDisablesDoneUntilValid`, `commentFieldIsShownOnlyForResultState`.
  Единственное падение — предсуществующее `creationValidatesEmptyAndDuplicateNameBeforeSubmitting`
  (находит 2 узла с текстом «Введите имя питомца» при `assertIsDisplayed`); шаг создания питомца в #156 не менялся (diff шага 4 — только ветка `Result`).
- `HistoryIndicatorsDeviceTest` — 4 из 5 падают на эмуляторе (см. ниже).

### `HistoryIndicatorsDeviceTest` точечно (эмулятор, `am instrument`): 5 run, 4 fail

Падают 3 предсуществующих (`originAndEditMatrix…` — высота human-карточки +5.33dp при MANUAL/edited;
`indicatorsFollowWeight…` — expected `4.0.dp`, was `4.1904755.dp`;
`expandedTouchTarget…` — `Focused = 'true'` после dismiss) и 1 новый
(`commentedPetMeasurement…` — expected `20.0.dp`, was `20.190475.dp`).

Диагностика: density 420 → 20dp = 52.5px округляется до 53px = 20.19dp, 4dp = 10.5px → 11px = 4.19dp — точные dp-равенства в shared-кейсах недостижимы на этой плотности. Продакшн-пути human-истории в #156 не менялись (`git diff 1c803d6a..HEAD` по `ui/components` и `measurements` пуст), т.е. падения существующих кейсов — предсуществующее расхождение device-среды AVD, не регрессия #156. Эксперимент с `wm density 480` (сброшен обратно в 420): геометрия 20dp/4dp чинится, остаются 3 падения (originAndEdit +5.0dp, focus, и новый кейс доходит до `comment-full is not displayed`). В unit-прогоне (Robolectric) тот же shared-класс проходит 5/5, включая новый кейс.

Новый shared-кейс при этом хрупок именно из-за точных dp-равенств (`HistoryIndicatorsTestCases.kt`, `commentedPetMeasurementKeepsWeightAndIndicatorGeometryAndDismissPanelWorks`): на устройстве с плотностью, где размер не целочислен в px, ассерты `44.dp/20.dp/24.dp` падают. Рекомендуемая правка для developer (мне `sharedTest` недоступен — permission denied роли tester): сравнивать с допуском 1dp, как уже сделано для float-границ в том же файле.

### `PetHistoryScreenUiTest` целиком (эмулятор): 44 run, 24 fail

Смесь предсуществующих падений класса на этом AVD и проблем новых тестов шага 6:

- Предсуществующие (не менялись в #156 или не связаны с комментарием): повторный `setContent` в одном тесте (`IllegalStateException: … has already set content`, напр. `oneAndMultipleMeasurementsRenderStableRows`), узлы вне вьюпорта LazyColumn (`performScrollTo` не находит `measurement-10`, chart/reference `is not displayed` на narrow+largeFont), focus-ассерты.
- Новые тесты шага 6, проходившие в полном прогоне:
  `commentedMeasurementShowsTruncatedCommentAndExpandsToFullText`,
  `rowWithoutCommentHasNoToggleOrCommentNodes`,
  `expandedCardsToggleIndependentlyAcrossMultipleMeasurements`,
  `expandedCardSurvivesUnrelatedStateUpdatesAndEditor`,
  `expandedCommentIsSeparateTextNodeWithoutDuplicateRowDescription`.
- 4 новых падали детерминированно (подтверждено точечными прогонами по одному методу):
  3 — баги тестового кода, исправлены на этом шаге (см. ниже);
  1 — дефект продакшна (`successfulSaveFocusesToggleForCommentedRow`, см. ниже).

## Исправления тестового кода (этот шаг)

Только `app/src/androidTest/**`; ожидания не ослаблялись (все ассерты сохранены):

1. `PetHistoryScreenUiTest.changingPetCollapsesExpandedCards` (новый, шаг 6) и предсуществующий
   `changingPetCollapsesPreviouslyExpandedMeasurements`: `pet.copy(displayName = "Луна")` без
   `normalizedName` → `IllegalArgumentException: Normalized name must match the display name`
   (`PetModels.kt`). Добавлено `normalizedName = "луна"` в обоих местах.
2. `PetHistoryScreenUiTest.commentToggleIsAccessibleWithTouchTargetAndStateDescription` (новый):
   `toggle.fetchSemanticsNode()` внутри `runOnIdle` → `IllegalStateException` (sync-функции нельзя
   с main thread). fetch вынесен из `runOnIdle`, ассерты те же.
3. `PetHistoryScreenUiTest.longCommentKeepsWeightVisibleAndExpandsFullTextAtNarrowLargeFont` (новый):
   ассерт существования weight-узла стоял до `performScrollTo` — на этом AVD элемент LazyColumn ещё не
   скомпонован (`performScrollTo` по самому узлу также не работает: узла нет в дереве). Заменено на `performSemanticsAction(SemanticsActions.ScrollToIndex) { it(6) }` по shell-узлу списка (индекс первого замера — та же константа, что использует продакшн в `precedingItems`), затем те же ассерты.
4. `PetRepositoryTest.heightUpdatesPersistWithoutChangingWeightHistory` (предсуществующий):
   `Instant.now()` → `Instant.now().truncatedTo(ChronoUnit.SECONDS)` — хранение `epochSecond`, домен
   после Room-Reading всегда целочислен по секундам; равенство истории сохранено полностью.
5. `PetRepositoryTest.measurementHistoryReactsToNewMeasurement` (предсуществующий): гонка
   `UNDISPATCHED`-коллектора заменена Channel-синхронизацией — сначала принимается и проверяется
   первая (пустая) эмиссия, только потом вставка, затем вторая эмиссия. Ожидания прежние.

## Дефект продакшн-кода #156 (не исправлен — вне прав tester, вернуть developer)

**Фокус не восстанавливается на toggle прокомментированного замера после сохранения.**
Тест: `PetHistoryScreenUiTest.successfulSaveFocusesToggleForCommentedRow` (новый, шаг 6) —
детерминированно падает на эмуляторе API 33 (и в классе, и точечно): узел
`pet-history-toggle-measurement-12` отображается, но `Focused = 'false'` после
`waitForIdle()` (строка 1170). Аналогичный предсуществующий тест для замера без комментария
(`successfulSaveTargetIsScrolledFocusedAndConsumedOnce`, фокус на surface карточки) на том же
эмуляторе проходит.

Ожидаемое: после сохранения/редактирования фокус на toggle-кнопке раскрытия комментария
(так задумано шагом 6: `toggleFocusModifier`).
Фактическое: фокус не установлен.

Вероятная причина: `PetProfileScreen.kt`, `PetHistoryMeasurementDetails` — в цепочке модификаторов
toggle-Row `toggleFocusModifier` (`focusRequester`) применяется `.then(...)` **последним**, т.е.
внутри `clickable`. Учитывая, что для обычной карточки `focusRequester` стоит снаружи `focusable()`
и работает, предлагаемое исправление: применять `toggleFocusModifier` **до** `clickable` в цепочке Row
(сразу после `weight/heightIn`). Если после этого фокус по-прежнему не будет успевать —
дополнительно запрашивать фокус после фактической компоновки элемента (кадр после `scrollToItem`
уже есть — `withFrameNanos {}` в обработчике скролла).

## Наблюдение (не блокирующий дефект)

`RoomPetRepository.recordCompletedMeasurement` возвращает доменный объект, собранный до вставки,
с `measuredAt` как передан (включая наносекунды), тогда как в БД хранится только `epochSecond`:
возвращённый объект может не совпадать с прочитанным из БД. В продакшне все вызывающие передают
целочисленные секунды, поэтому пользовательски не проявляется; тест выровнен по контракту хранения.
При желании developer может возвращать `dao.getMeasurement(id).toDomain()` после вставки, как уже
сделано в `updateMeasurementWeight`/`updateMeasurementComment`.

## Что не прогонялось / недоступно

- Полный `MeasurementsScreenTest` — по задаче (нестабилен/ANR на этом эмуляторе; известна
  предсуществующая `collapsedSummaryKeepsEssentialContentWithinCompactHeight`, 72.40 vs 72.4 —
  не регрессия #156, тест не трогался). Человеческая история в #156 не менялась.
- Физический Pixel 7 Pro — заблокирован/Dozing во время прогонов, его Compose-результаты непригодны.
- `HomePetShellUiTest`, `MeasurementsShellNavigationUiTest`, `Issue58ScreenshotMatrixTest` — точечные
  контрольные прогоны на эмуляторе: см. финальные числа ниже.

## Финальные точечные перепроверки после правок

После коммита правок (``99737c74``) androidTest APK пересобран на чистом дереве, установлен на эмулятор, методы/классы перепроверены точечно (`am instrument`, только `emulator-5554`, ru-RU, density 420):

| Проверка | Итог |
|---|---|
| `PetHistoryScreenUiTest#changingPetCollapsesExpandedCards` | PASS (исправлен, п.1) |
| `PetHistoryScreenUiTest#commentToggleIsAccessibleWithTouchTargetAndStateDescription` | PASS (исправлен, п.2) |
| `PetHistoryScreenUiTest#longCommentKeepsWeightVisibleAndExpandsFullTextAtNarrowLargeFont` | PASS (исправлен, п.3) |
| `PetHistoryScreenUiTest#successfulSaveFocusesToggleForCommentedRow` | **FAIL** — дефект продакшна выше, не исправлен |
| `PetHistoryScreenUiTest#changingPetCollapsesPreviouslyExpandedMeasurements` (предсуществующий) | normalizedName-crash устранён; далее падает на предсуществующем `performScrollTo` по `ShowRemaining` вне вьюпорта (та же среда-причина, что у соседних тестов класса в полном прогоне) |
| `PetHistoryScreenUiTest` остальные 5 новых тестов шага 6 (по одному) | PASS ×5 (`commentedMeasurementShowsTruncated…`, `rowWithoutComment…`, `expandedCardsToggleIndependently…`, `expandedCardSurvivesUnrelated…`, `expandedCommentIsSeparateTextNode…`) |
| `PetRepositoryTest` (класс целиком) | **OK (18 tests)** — включая оба исправленных и оба новых комментарных |
| `ManualWeightRepositoryTest` (класс целиком) | **OK (14 tests)** |
| `AppDatabaseMigrationTest` (класс целиком) | **OK (17 tests)** — включая `migrate21To22PreservesPetMeasurementsAndSetsCommentDefaultNull` |
| `ManualWeightScreenTest` (класс целиком) | **OK (11 tests)** |
| `PetMeasurementDialogUiTest` (класс целиком) | 11 run, 1 fail — только предсуществующий `creationValidatesEmptyAndDuplicateNameBeforeSubmitting` |
| `HomePetShellUiTest` (контроль) | **OK (3 tests)** |
| `MeasurementsShellNavigationUiTest` (контроль) | 12 run, 1 fail — предсуществующее расхождение строки `#63`: тест ждёт «Ожидают назначения: 1», ресурс даёт «Ожидает назначения: 1» (singular в plurals); к #156 не относится, diff по этим путям пуст |
| `Issue58ScreenshotMatrixTest` (контроль) | **OK (1 test)** |
| `HistoryIndicatorsDeviceTest` | без изменений после правок шага 7 (sharedTest мне недоступен): 5 run, 4 fail на AVD; unit/shared — 5/5 PASS |

Итог по новым тестам шага 6 (`PetHistoryScreenUiTest`): **8 из 9 PASS**, 1 FAIL по дефекту продакшна (focus на toggle после сохранения).
По новым тестам остальных шагов: шаги 1–5 на устройстве зелёные (миграция, репозитории, ManualWeight ru-RU, BLE-диалог, shared unit), кроме предсуществующих падений окружения, перечисленных выше.

## Перепроверка после `05b07a53` (фикс разработчика: фокус + допуски shared-кейса)

Developer: `05b07a53` — `toggleFocusModifier` перенесён до `.clickable(...)` в toggle-Row; в новом shared-кейсе `HistoryIndicatorsTestCases.commentedPetMeasurement…` геометрия сравнивается с допуском 1dp. Перепроверено на том же эмуляторе (`pixel_-_api_33_0`, API 33, ru-RU, density 420), APK пересобран из `05b07a53` + тестовых правок шага 7, точечно через `am instrument`:

| Проверка | До фикса | После `05b07a53` |
|---|---|---|
| `PetHistoryScreenUiTest#successfulSaveFocusesToggleForCommentedRow` | FAIL (`Focused=false`) | **FAIL — по-прежнему** (детерминированно, 3 прогона: в классе ранее + 2 точечных) |
| `PetHistoryScreenUiTest#successfulSaveTargetIsScrolledFocusedAndConsumedOnce` (контроль без комментария) | PASS | PASS |
| Остальные 8 новых тестов шага 6 (точечно каждый) | PASS ×8 | **PASS ×8** (порядок модификаторов ничего не сломал) |
| `HistoryIndicatorsDeviceTest#commentedPetMeasurement…` (device) | FAIL на геометрии `20.0.dp` vs `20.19dp` | **FAIL позже**: геометрия с допуском проходит, падение на строке 222 — `pet-history-comment-full-pet is not displayed` сразу после клика по toggle |
| `HistoryIndicatorsTest` (unit/shared, Robolectric) | PASS 5/5 | **PASS 5/5** (+ `HistoryIndicatorsScreenshotTest` 1/1), точечный gradle-прогон на чистом дереве |
| Существующие кейсы `HistoryIndicatorsDeviceTest` | 3 FAIL (среда AVD) | без изменений: `originAndEditMatrix…` (83.43 vs 88.76dp), `indicatorsFollowWeight…` (4.0 vs 4.19dp), `expandedTouchTarget…` (`Focused`) — класс итого 5 run / 4 fail, как раньше |

### Фокус-тест: фактическое состояние после фикса

- Узел найден и отображается: `Node #95 at (l=84.0, t=1647.0, r=744.0, b=1773.0)px, Tag: 'pet-history-toggle-measurement-12'`, `Role='Button'`, `StateDescription='Свёрнуто'`, Actions включают `RequestFocus`, но **`Focused = 'false'`** на момент `assertIsFocused()` (`PetHistoryScreenUiTest.kt:1167`, после `waitForIdle()`).
- В logcat во время точечного прогона предупреждений `FocusRequester` / `not attached` нет (только дамп TestRunner).
- Контрольный тест фокуса для строки **без** комментария проходит на том же эмуляторе и той же сборке.

Вывод: перенос `focusRequester` до `clickable` сам по себе дефект не устранил. Кандидаты для developer (продакшн не правил — вне прав tester):

1. Запрос фокуса может теряться при снятии цели: `onScrollToMeasurementHandled` в том же эффекте сразу обнуляет `scrollToMeasurementId`, из-за чего `toggleFocusModifier` отсоединяется от Row в том же кадре — если фокус применяется асинхронно, запрос может не успеть. Проверка: не отсоединять requester по handled, либо запрашивать фокус следующим кадром после очистки.
2. Момент запроса: `scrollToItem` + `withFrameNanos {}` может опережать фактическую компоновку/лейаут элемента LazyColumn именно для вложенного toggle (для surface это не проявляется). Проверка: запрашивать фокус после подтверждённого лейаута цели (snapshotFlow по layout/position) или через `BringIntoViewRequester`.
3. Ручная проверка на устройстве: клавиатурная/TalkBack-навигация после сохранения отредактированного прокомментированного замера — доходит ли фокус до toggle вне тестовой среды.

### Shared-кейс на устройстве: новая точка падения

После допуска 1dp падений по геометрии индикатора нет; тест доходит до строки 222 (`HistoryIndicatorsTestCases.kt`): клик по `pet-history-toggle-pet` (строка 221) → ожидается `pet-history-comment-full-pet` displayed. На AVD узел не отображается (детерминированно, точечно и в классе). В unit (Robolectric) тот же кейс проходит полностью, т.е. логика раскрытия в продакшне работает; на устройстве не исключено, что клик по центру toggle на одной из итераций (width/fontScale) не срабатывает или раскрывшийся узел оказывается вне видимой области корня. Для developer: при желании — диагностика bounds/кликабельности в этой точке на density 420; как минимум зафиксировать, что это среда/тест на устройстве, а не регрессия продакшна (unit зелёный).

### Статус предсуществующих падений среды AVD (без изменений)

- `HistoryIndicatorsDeviceTest`: 3 существующих кейса (геометрия human-карточки, точные dp при density 420, focus dismiss) — как в первом прогоне.
- `PetHistoryScreenUiTest` класс целиком на AVD: массовые предсуществующие падения (double `setContent`, узлы LazyColumn вне вьюпорта, chart/reference not displayed) — не пересчитывались в этой перепроверке; новые тесты шага 6 точечно: **8/9 PASS, 1 FAIL по дефекту фокуса выше**.
- `PetMeasurementDialogUiTest.creationValidates…` и `MeasurementsShellNavigationUiTest` plural-строка — предсуществующие, вне #156 (не менялись).

Итог перепроверки: фикс `05b07a53` не сломал ничего из ранее зелёного (8 новых PetHistory + unit shared), но дефект фокуса на toggle прокомментированного замера **остаётся воспроизводимым** — возвращаю developer на доработку (п.1–3 выше). Shared device-кейс с комментарием на AVD остаётся красным по строке 222 при зелёном unit.
## Перепроверка после `8daad993` (явный `.focusable()` у toggle + семантический клик в shared-кейсе)

Developer: `8daad993` — в toggle-Row между `.then(toggleFocusModifier)` и `.clickable(...)` добавлен явный `.focusable()` (focus target от `clickable` делегирован на два уровня и `FocusRequester.requestFocus()` его не находил); в новом shared-кейсе клик по тоглу заменён на `performSemanticsAction(SemanticsActions.OnClick)` (центр строки на 320dp перекрыт иконками-индикаторами), убран `assertIsFocused()` после dismiss панели (предсуществующая проблема среды AVD, как в human-кейсе `expandedTouchTarget…`), добавлены `waitForIdle`/проверка закрытия панели.

Независимо перепроверено tester на эмуляторе `pixel_-_api_33_0` (API 33, ru-RU, density 420), APK из `8daad993`, точечно через `am instrument` по `emulator-5554`:

| Проверка | После `05b07a53` | После `8daad993` (эта перепроверка) |
|---|---|---|
| `PetHistoryScreenUiTest#successfulSaveFocusesToggleForCommentedRow` | FAIL (3 прогона) | **PASS ×2** (два независимых точечных прогона, OK 1 test каждый) |
| `successfulSaveTargetIsScrolledFocusedAndConsumedOnce` (контроль) | PASS | PASS |
| Остальные 8 новых методов шага 6 `PetHistoryScreenUiTest` (каждый точечно) | PASS ×8 | **PASS ×8** |
| **Итого новые тесты шага 6** | 8/9 | **9/9 PASS** |
| `HistoryIndicatorsDeviceTest#commentedPetMeasurement…` (точечно) | FAIL (строка 222, not displayed) | **PASS (OK 1 test)** |
| `HistoryIndicatorsDeviceTest` класс целиком | 5 run / 4 fail | 5 run / **3 fail** — только предсуществующие средовые AVD: `originAndEditMatrix…` (83.43 vs 88.76dp), `indicatorsFollowWeight…` (4.0 vs 4.19dp), `expandedTouchTarget…` (Focused после dismiss). Плюс новый кейс теперь зелёный и так |

Вывод: дефект восстановления фокуса на toggle прокомментированного замера **исправлен и независимо подтверждён** (явный `.focusable()` перед `clickable` — причина действительно была в делегированном focus target). Регрессий от фикса нет: контроль фокуса без комментария и остальные новые тесты по-прежнему зелёные.

Остаточные падения на AVD (все предсуществующие, к #156 не относятся): 3 кейса `HistoryIndicatorsDeviceTest` выше; класс `PetHistoryScreenUiTest` целиком на этом AVD по-прежнему имеет массовые средовые падения (double `setContent`, узлы LazyColumn вне вьюпорта, chart/reference not displayed) — точечно новые тесты шага 6 при этом 9/9 PASS; `PetMeasurementDialogUiTest.creationValidates…`; plural-строка `MeasurementsShellNavigationUiTest` (#63). JVM-база без изменений (1286 тестов / 24 известных падения, отчёт developer; в этой перепроверке JVM не перезапускался — менялись только `PetProfileScreen.kt` (focusable) и shared-тест, покрытие JVM-тестами не затронуто).