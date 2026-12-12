# Sample: an app that is mostly data

A streaming app for Android, iOS and desktop. Everything that makes it *this* app is data; the code is a framework
that could draw any app described the same way.

```
content/      the app, as JSON, one file per route: every component, screen, layout, colour, list and action
pushes/       changes a server could send while the app runs, from a new title to a whole other look
server/       a fake backend standing in for a real server: it makes up the catalogue and the user and serves content/
hooks/        the framework, cut down: Spellbook's client, a handful of primitives, and components drawn from templates
shared/       draws the component `app`; that's all
androidApp/, desktopApp/, iosApp/   one entry point each, naming its platform
```

## What the code knows

A few primitives, which lay out and paint and know nothing of any app: `box`, `row`, `column`, `text`, `spacer`,
`progress`, `field`, `crossfade`, and `list`, which is lazy: a LazyColumn, LazyRow or lazy grid. Each takes generic
values: sizes, colours, gradients, corners, padding, insets, and `onTap`, an action.

## What content says

- **Components are templates.** Any type that isn't a primitive is a component whose template is in content, at
  `ux.<platform>.<type>`, or for what a platform doesn't define for itself, `ux.common.<type>`. The template is
  computed with the component as `item`, and what it computes to is drawn, primitives or more components. So a
  `rail`, a `poster`, a `banner`, a tab bar and the app itself are all content.
- **Each platform has its own UX, in data.** `ux.desktop.app` puts the tabs in a sidebar and `ux.common.app` puts
  them at the bottom; `ux.ios.tabs`, `ux.ios.poster` and `ux.ios.screen` look like iOS; `ux.desktop.poster` is
  landscape. The screens are the same components on every platform, drawn as each platform's templates say.
- **Screens are components.** `ux.common.home`, `detail`, `search` and `profile`. Which shows is `session.screen`.
- **Actions are data.** A component's `onTap`, or a list's `onItemTap`, is a plain map, kept as it is until tapped:
  ```json
  {"do": [{"set": "session.selected", "to": {"{returns}": {"item": ["id"]}}}, {"push": "detail"}]}
  ```
  Routes and values are computed when it is tapped, with what was tapped as `item`; `push`, `back` and `tab` move
  between screens, kept in `session.tab`, `session.stack` and `session.screen`.
- **The theme is data.** `theme` holds the colours, a pair for each genre among them.

## Running it

- Desktop: `./gradlew :desktopApp:run`
- Android: `./gradlew :androidApp:installDebug`
- iOS: `xcodegen generate` in `iosApp`, then open `SpellbookSample.xcodeproj` and run.

Needs AnySubscripts in the local Maven repository: run `./gradlew publishToMavenLocal` in an AnySubscripts checkout.

## Debug builds

A long press on any component shows it, the template behind it and what that computes to for this component, live,
and lets you edit the template there: every component of that type changes. An overlay shows frames a second,
components drawn from templates, results computed a second, and how long new components wait for their first.

On Android they also take pushes, as a server would send them:

```sh
adb shell mkdir -p /sdcard/Android/data/spellbook.sample/files
adb push pushes/ios-look.json /sdcard/Android/data/spellbook.sample/files/ios-look.json
adb shell am broadcast -a spellbook.sample.PUSH --es file ios-look.json
```

- `title`, `layout`, `kids`: a new title and banner, a new rail defined in the push, a new tab with its own screen.
- `ios-look`, `android-look`: Android drawn with the iOS templates, and back.
- `stress-rails`, `stress-search`: a rail for every genre and every pack with every title in each, and a search
  grid of every title, to see how it holds up.

Release builds have none of this.
