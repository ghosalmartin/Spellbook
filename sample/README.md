# Sample: an app that is mostly data

A streaming app for Android, iOS and desktop. Everything that makes it *this* app is data; the code is a framework
that could draw any app described the same way.

```
content/      the app: every screen, the tab bar, every list and every action, as JSON, one file per route
pushes/       changes a server could send while the app runs: a new title, a new layout, a new tab
server/       a fake backend standing in for a real server: it makes up the catalogue and the user and serves content/
hooks/        framework: Spellbook's client, Compose hooks that compute content and perform its actions
components/   framework: how each type of component looks, and nothing about what is shown
shared/       framework: connects to the server and draws whatever screen the session points to
androidApp/, desktopApp/, iosApp/   one entry point each
```

## What the data says

- **Screens are trees of components.** `content/screens.home.json` computes `{"type": "screen", "title": "Tonight", "children": [banner, rails…]}`, reading the derived lists in `content/derived.*.json`, which read the catalogue and the user. The tab bar is `content/screens.shell.json`.
- **Actions are data.** A component's `onTap` or `onItemTap` is a plain map, kept as it is until it is tapped:
  ```json
  {"do": [{"set": "session.selected", "to": {"{returns}": {"item": ["id"]}}}, {"push": "detail"}]}
  ```
  Routes and values are computed when it is tapped, with the tapped component as `item`; `push`, `back` and `tab` move between screens.
- **Navigation is data.** `session.tab` and `session.stack` in the store say which screen shows.

So which rails exist and in what order, what is in them, who sees the banner, what Play does, which tabs there are
and what is on each: all of it changes by changing content, with no new build.

## What the code knows

The components know types (`rail`, `banner`, `grid`, `button`, `chips`…) and how to draw them. `shared/` knows to
draw `screens.shell` at the bottom and `screens.<current>` above it. Nothing in the code names a screen, a rail, a
genre or a pack, and a type no component knows is shown as such rather than dropped.

## Running it

- Desktop: `./gradlew :desktopApp:run`
- Android: `./gradlew :androidApp:installDebug`
- iOS: `xcodegen generate` in `iosApp`, then open `SpellbookSample.xcodeproj` and run.

Needs AnySubscripts in the local Maven repository: run `./gradlew publishToMavenLocal` in an AnySubscripts checkout.

## Debug builds

A long press on any component shows it as drawn, what the store holds behind it before anything is computed, what
that computes to, live, and lets you edit it there. On Android they also take pushes, as a server would send them:

```sh
adb shell mkdir -p /sdcard/Android/data/spellbook.sample/files
adb push pushes/kids.json /sdcard/Android/data/spellbook.sample/files/kids.json
adb shell am broadcast -a spellbook.sample.PUSH --es file kids.json
```

and a Kids tab appears, with its own screen. Release builds have neither.
