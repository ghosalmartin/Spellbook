# Sample: an app that is all content

A streaming app for Android, iOS and desktop. Everything that makes it *this* app is content: components, screens,
layout, colours and actions, with a different UX for each platform. The code is a framework that could draw any app
described the same way. It is a cut-down version of that framework, to try the idea and see how it performs.

```
content/      the app, as JSON, one file per route: every component, screen, layout, colour, list and action
pushes/       changes a server could send while the app runs, from a new title to a whole other look
lexicon/      the vocabulary of content, as a Lexicon in TaskPaper: the store's routes, and each primitive's values
validator/    checks content and pushes against the lexicon and Spellbook's schema before they are built in
server/       a fake backend standing in for a real server: it makes up the catalogue and the user and serves content/
hooks/        the framework, cut down: Spellbook's client, a handful of primitives, and components drawn from templates
shared/       draws the component `app`; that's all
androidApp/, desktopApp/, iosApp/   one entry point each, naming its platform
```

## What the code knows

A few primitives, which lay out and paint and know nothing of any app: `box`, `row`, `column`, `text`, `spacer`,
`progress`, `field`, `crossfade`, and `list`, which is lazy: a LazyColumn, LazyRow or lazy grid. Each takes generic
values: sizes, colours, gradients, corners, padding, insets, and `onTap`, an action.

### Primitives

| Type | Draws | Its own values |
|---|---|---|
| `box` | `children` on top of each other | `contentAlign` |
| `column`, `row` | `children` in a line | `spacing`, `arrange`, `align`, `scroll` |
| `list` | `items`, lazily: as a LazyColumn, a LazyRow or a lazy grid | `direction`, `each`, `onItemTap`, `onItemAppear`, `itemAppearAfter`, `context`, `columns` or `minWidth`, `itemWidth`, `itemHeight`, `itemAspect`, `spacing`, `contentPadding` |
| `text` | `text`, or a list of parts joined, `{"percent": 0.5}` among them | `size`, `weight`, `color`, `maxLines`, `uppercase`, `spacing`, `textAlign` |
| `spacer` | space | `size`, or `weight` |
| `progress` | a bar | `value`, `color`, `track` |
| `field` | a text input | `placeholder`, `text`, `onChange`, performed with the text as `item` |
| `crossfade` | `child`, fading when `key` changes | |

All of them take `width`, `height`, `fill`, `aspect`, `weight`, `align`, `margin`, `padding`, `background`,
`gradient`, `corners`, `border`, `alpha`, `insets`, `onTap`, `onAppear`, `appearAfter` and `inspect`.

## What content says

- **Components are templates.** Any type that isn't a primitive is a component whose template is in content, at
  `ux.<platform>.<type>`, or for what a platform doesn't define for itself, `ux.common.<type>`. The template is
  computed with the component as `item`, and what it computes to is drawn, primitives or more components. So a
  `rail`, a `poster`, a `banner`, a tab bar and the app itself are all content.
- **Each platform has its own UX, in data.** `ux.desktop.app` puts the tabs in a sidebar and `ux.common.app` puts
  them at the bottom; `ux.ios.tabs`, `ux.ios.poster` and `ux.ios.screen` look like iOS; `ux.desktop.poster` is
  landscape. The screens are the same components on every platform, drawn as each platform's templates say.
  For instance, a banner, from `content/ux.common.banner.json`, shortened:
  ```json
  {"{returns}": {"object": {
    "type": "box", "corners": 16, "padding": 20,
    "onTap": {"{returns}": {"item": ["onTap"]}},
    "children": {"{returns}": {"list": [{"{returns}": {"object": {
      "type": "text", "size": 22, "weight": "bold", "text": {"{returns}": {"item": ["title"]}}
    }}}]}}
  }}}
  ```
  and a screen uses it as `{"type": "banner", "title": "Go premium", "onTap": {"do": [{"tab": "profile"}]}}`.
- **Screens are components.** `ux.common.home`, `detail`, `search` and `profile`. Which shows is `session.screen`.
- **Actions are data.** A component's `onTap`, or a list's `onItemTap`, is a plain map, kept as it is until tapped:
  ```json
  {"do": [{"set": "session.selected", "to": {"{returns}": {"item": ["id"]}}}, {"push": "detail"}]}
  ```
  Routes and values are computed when it is tapped, with what was tapped as `item`; `push`, `back` and `tab` move
  between screens, kept in `session.tab`, `session.stack` and `session.screen`.
- **Analytics are data.** A `track` step in an action sends an event, its properties computed like any value:
  `{"track": {"event": "tile_tap", "id": {"{returns}": {"item": ["id"]}}}}`. Any primitive's `onAppear` is an action
  performed once it has been drawn for `appearAfter` milliseconds, and a list's `onItemAppear` does the same for
  each element as it scrolls into view, once, so a fast scroll reports nothing. A list's `context` is given to its
  elements' actions, so an impression can say which rail it was in. Content here tracks screen views, impressions,
  tile taps, Play, Unlock and the banner. The hooks hand the events to the app's `Analytics`; the sample's prints
  them and keeps the latest at `analytics.events`, which debug builds show under the performance overlay.
- **The theme is data.** `theme` holds the colours, a pair for each genre among them.

## Checking content

[`lexicon/sample.taskpaper`](lexicon/sample.taskpaper) is the vocabulary content is written in, as a
[Lexicon](https://github.com/thousandyears/Lexicon): one lemma per line, nested by tabs, `+` for what a lemma is a
kind of. Under `sample`:

- `type` holds the kinds of value: `number`, `colour`, `action`, `component`, choices such as `alignment`, and shapes such as `padding` and `title`;
- `primitive` holds each primitive and the values it takes, every one a kind of `primitive.common` for the values all take;
- `store` holds the routes: `catalog`, `user`, `config`, `session`, `derived`, `theme`, `analytics`, and `ux.<platform>`
  for templates. A `list` takes indices and a `keyed` lemma any key, with the lemma's children below either.

`./gradlew :validator:test` checks every file in `content/` and every push against it, and every expression against
Spellbook's schema, `from` included: each file's route is in the store; each route read with `from` or written with
`set` is, as far as its keys are written out; each component's type is a primitive or has a template; a primitive
has only the values its lemma lists, each of the right kind. Problems say the file and the JSON path. The server
runs it before building content in, so content that fails stops the build.

## Performance

First numbers, on a Pixel 8 Pro at 120 Hz, in a debug build, flinging through the `stress-rails` push:

| | |
|---|---|
| A new component's wait for its first result | 9 ms on average, 12 ms at worst |
| Frame time, median | 5 ms |
| Frame time, 90th, 95th and 99th percentile | 19 ms, 29 ms, 44 ms |
| Janky frames | 5.8% |

Debug builds aren't optimised; a release build is the measure that counts, and comes next.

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
