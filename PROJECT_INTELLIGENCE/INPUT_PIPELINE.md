# Input Pipeline — SkyTaps

Source-level trace of every text-input and keyboard execution path. Verified by reading `PhoneService.kt`, `Steps.kt`, `BrowserActions.kt`, `Typist.kt`, `DeviceHands.kt`, `SkydiveSession.kt`, `ComputerUse.kt`, `Realtime.kt`, `ListeningService.kt`, and grep across `app/src/main`. No IME app or direct clipboard manager exists in the baseline.

## 1. Summary matrix

| Entry | Path | Mechanism | API dependency | Guards |
|---|---|---|---|---|
| Local/Planner/Live tool `type` | `PhoneService.tool` → `Step(Kind.TYPE)` → `PhoneService.act` → `perform(node, step)` | `AccessibilityNodeInfo.ACTION_SET_TEXT` with `ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE` (replaces full field text) | any supported API (minSdk 30) | `Screen.validate` (editable, non-blank), `ActionPolicy.decide` (REVIEW/BLOCK for sensitive fields), overlay approval for REVIEW; verified by re-reading screen for `fieldValue == step.text` |
| Local/Planner/Live tool `search` | `PhoneService.act` → `BrowserActions.submitSearch` | Focuses search field via tap if needed; types query with `act(Kind.TYPE)`; submits | API 33+ `inputMethod.currentInputConnection.performEditorAction(code)`; fallback `ACTION_IME_ENTER` on node; fallback uniquely named search button tap | target must be search field (`isSearchField`), query ≤300 chars, non-blank; re-check focus/text/app before submit; awaits verified results view |
| Skydive `computer.text` | `SkydiveSession.text` → `DeviceHands.type` → `Typist.type` | API 33+: `Typist.Connection.currentInputConnection.commitText`; else node `ACTION_SET_TEXT` preserving current selection (uses `TextEdits` for delete before/after) | API 33+ accessibility input connection; fallback any API | text ≤8192; `DeviceHands.canControl` blocks packages; `Typist.isSensitive` refuses password fields; frame freshness/chain stamp |
| Skydive `computer.press` / `hotkey` / `hold` / `release` | `SkydiveSession.key/hold/release` → `DeviceHands.key` → `Typist.key` | Navigation keys via `performGlobalAction` (back, home, recents, all-apps/spotlight); editing chords via input connection context-menu or node actions; character keys via `Typist.type`; key events via `AccessibilityInputConnection.sendKeyEvent`; enter/tab/delete variant handling | API 33+ connection for key events/menu; node actions fallback for select/copy/cut/paste; `ACTION_IME_ENTER` for enter fallback | password fields allow only navigation/Enter; `DeviceHands.canControl`; modifiers held ≤ `HOLD_LIMIT_MS` (10 s); chain stamp invalidation after c/x/v/z/y |
| Skydive negative/relative mouse | `SkydiveSession.move/click/drag/scroll` → `DeviceHands` | `AccessibilityService.dispatchGesture` (`GestureDescription`) with pointer overlay | Accessibility gesture capability (`canPerformGestures=true`) | fresh picture, `canControl`, blocked packages, pointer/clamp geometry |
| Gemini computer-use `type` | `ComputerUse.computerStep` → `Step(Kind.TYPE or SEARCH)` → `PhoneService.act` | Same as PhoneService type/search above | same | focused unique editable control; text 1..500; `Screen.validate`; reject if `decide == BLOCK` |
| Gemini `drag_and_drop` | `computerStep` → `Step(Kind.DOWN/UP)` → node scroll actions | `ACTION_SCROLL_FORWARD`/`ACTION_SCROLL_BACKWARD` | any supported API | unique scrollable hit target, vertical-only, `Screen.validate` |
| Screen reading | `PhoneService.readScreen` → `ScreenReader` | `AccessibilityNodeInfo` tree traversal (`RootInActiveWindow`, windows) | Accessibility | excludes own package events; private/screenshot interactions pause observation |
| Screenshots | `PhoneService.screenshot` | `GLOBAL_ACTION_TAKE_SCREENSHOT` (system notification/save; no pixels in app) | Accessibility global action | keyguard/window check, `takingScreenshot`, overlay hidden |
| Screen frames (Skydive/Planner) | `ScreenFrames` | `WindowManager.takeScreenshotOfWindow` (API 34+) or `AccessibilityService.takeScreenshot`; JPEG encode `Dispatchers.Default` | API 30+ / 34+ | `privateInteraction`/visual planning flags, screenshot during capture |

## 2. PhoneService text path (details)

- `Steps.decodeStep` allows text only for `type`, `search`, `done`, `stop`, `launch`, `scroll_until`; max length 500; `type`/`search` require a target control id. `Screen.validate` requires editable non-blank for `TYPE`, search field + `validQuery` (≤300 chars, no ISO control) for `SEARCH`.
- `PhoneService.act(before, step, checkTurn)`:
  - Validates step against `before`.
  - `Kind.SEARCH` delegates to `BrowserActions.submitSearch`.
  - `Kind.TYPE` goes through `ActionPolicy.decide`; sensitive fields/labels trigger `REVIEW`, blocked contexts throw `UserNotice`. On approval/`RUN`, `perform(current.controls[resolved], step)` calls `node.performAction(ACTION_SET_TEXT, ...)`.
  - Post-action verification loops (90/130/230/380/600 ms) require the screen to change and, for `TYPE`, an item's `fieldValue == step.text`; otherwise throws `UserNotice`.
- `BrowserActions.submitSearch`:
  - Taps the field if not focused, waits for `state == "focused"` via `awaitView`.
  - Types through `act(Kind.TYPE)` unless field already equals query and not sensitive.
  - Re-reads screen, requires `field.state == "focused"`, `fieldValue == query`, and `decide(Step(Kind.TYPE,...)) == RUN`.
  - Submission: on API 33+, if `inputMethod.currentInputEditorInfo` belongs to current app, input is started and action is `IME_ACTION_SEARCH` (or `IME_ACTION_GO` in Chrome) → `method.currentInputConnection.performEditorAction(code)`. Else if node advertises `ACTION_IME_ENTER` → `node.performAction(ACTION_IME_ENTER.id)`. Else taps unique `search_button`/`search_go_btn`/`submit_search` node. Awaits verified results view (`changedAfterSearch`), else throws `UserNotice`.

## 3. Typist / Skydive path (details)

`Typist(private val service: AccessibilityService)`:

- **Target discovery** (`focusedField()`): first `service.findFocus(FOCUS_INPUT)` if focused + editable; otherwise BFS up to `MAX_NODES = 600` across focused/active windows and `rootInActiveWindow` for `isFocused && isEnabled && editable` (editable = `isEditable` || class ends `EditText` || has `ACTION_SET_TEXT`).
- **IME connection**: `Typist.Connection(service) : InputMethod(service)` (API 33+), created in `PhoneService.onCreateInputMethod()`; records `EditorInfo` in `onStartInput` and clears on `onFinishInput`. Selected only if `currentInputStarted`, editor non-null, and editor package matches focused node/active window package. This is an accessibility-provided input method connection, **not** an installed/selected soft keyboard IME; no `InputMethodService` exists.
- **Sensitive guard** (`isSensitive`): node `isPassword`, or API 33+ editor `inputType` variation password (`TEXT_VARIATION_PASSWORD`, `VISIBLE_PASSWORD`, `WEB_PASSWORD`, `NUMBER_VARIATION_PASSWORD`). `type()` returns `Outcome.REFUSED`; `key()` allows only navigation/Enter on sensitive fields.
- **Typing**: API 33+ `currentInputConnection.commitText(text, 1, null)`; otherwise node `ACTION_SET_TEXT` with full text computed from current node text + selection (`replaceSelection`) and then `ACTION_SET_SELECTION` to place caret after inserted text.
- **Keys**:
  - System keys via `performGlobalAction`: `back`/`escape`/Alt+Left/Cmd+`[` → `GLOBAL_ACTION_BACK`; `go_home` → HOME; `recents` → RECENTS; `spotlight`/Cmd+Space → `GLOBAL_ACTION_ACCESSIBILITY_ALL_APPS` (API 31+).
  - Primary-chord editing (`editing`): `a/c/x/v/z/y` map to `android.R.id.selectAll/copy/cut/paste/undo/redo` via input connection `performContextMenuAction` (API 33+) or node actions `ACTION_SET_SELECTION(0..len)` / `ACTION_COPY` / `ACTION_CUT` / `ACTION_PASTE`; editor movement chords (left/right/up/down/backspace/enter) send key events or enter.
  - Non-primary keys: space/characters → `type`; enter → editor action from `EditorInfo.imeOptions` (`GO/SEARCH/SEND/NEXT/DONE/PREVIOUS` when declared, not multiLine, no `IME_FLAG_NO_ENTER_ACTION`) via `performEditorAction`, else Enter key event through connection, else node `ACTION_IME_ENTER`; tab/shift-tab → `performEditorAction(IME_ACTION_NEXT)` or Tab key event; backspace/forward_delete → DEL/FORWARD_DEL key events or node text replacement; arrows/home/end/page keys → DPAD/MOVE_HOME/MOVE_END/PAGE key events via connection (node fallback unavailable except delete via replacement).
- **KeyChord mapping** (`SkydiveSession.key/hotkey`): `select_all`=Cmd+A, `copy`=Cmd+C, `cut`=Cmd+X, `paste`=Cmd+V, `undo`=Cmd+Z, `redo`=Cmd+Shift+Z, `back`=`back`, `home`=`go_home`, `recents`=`recents`, `spotlight`=`spotlight`; arbitrary characters parsed by `KeyChord.parse`.
- **DeviceHands**: `type`/`key` post to session handler, check `mayAct` (`overlay.closed`, turn epoch, `canControl()`), wrap `Typist` in `runCatching` defaulting to `Outcome.REFUSED`; `key` delays completion 30 ms on `DONE`. `BLOCKED` packages include SkyTaps (`io.github.himanshujain112.skytaps`), permission controllers, package installers (see `DeviceHands.kt`).
- **SkydiveSession text/key guards**: `text` requires length 1..8192 and usable fresh/chain picture; `key` requires usable picture & `canControl`; chain continuation allows keys/text on same stamp; sensitive/held state limits.

## 4. Clipboard implementation

- **No direct clipboard API usage**: grep found no `ClipboardManager`, `ClipData.newPlainText`, or primary-clip calls in `app/src/main/java`.
- **Indirect clipboard access**:
  - `Typist.editing` performs `copy`, `cut`, `paste` through `AccessibilityInputConnection.performContextMenuAction(android.R.id.copy/cut/paste)` on API 33+ or `AccessibilityNodeInfo.ACTION_COPY/ACTION_CUT/ACTION_PASTE` fallback. Actual clipboard content is never read by the app; Android performs the edit in the focused field.
  - `SkydiveSession.hotkey` maps `copy`/`cut`/`paste`/`select_all`/`undo`/`redo` to these Typist chords; `SkydiveSession.key` ends chain after c/x/v/z/y.
  - `PhotoCaptureActivity` uses `ClipData.newRawUri` to grant a FileProvider URI to the camera activity — this is an Intent `ClipData` for URI permission, not the system clipboard.
- Shizuku integration adds **no** clipboard access.

## 5. Keyboard/command entry surfaces

- `CommandActivity` (text/voice command entry) and `FloatingControls` call `PhoneService.runCommand(command)` (local command parser → steps/planner path) or drive `ListeningService`.
- `SkydiveSayActivity` feeds Skydive voice/text; `SkydiveSession` handles resulting `computer.*` commands.
- Quick Settings tile `SkydiveTile` and Assist alias `SkydiveAssist` start/navigate Skydive.
- Text typed into SkyTaps' own UI is excluded from accessibility observation/control (`event.packageName == packageName` ignored in `onAccessibilityEvent`; `DeviceHands.BLOCKED` includes own package).

## 6. Shizuku impact on input pipeline

- None. The Shizuku shell bridge is read-only (`getprop` queries) and is **not** wired to `PhoneTool.actions`, `Steps.Kind`, `Typist`, `DeviceHands`, `ComputerUse`, or `SkydiveSession`.
- No `input text`, `input keyevent`, `am`, or clipboard shell command is exposed; Android shell `input` would bypass accessibility policy/approval guards, so it is deliberately not part of `ValidatedShellOperation`.
- Existing `StepsTest` assertion that `{"action":"shell"}` is rejected remains valid and is preserved.
