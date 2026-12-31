# Change Cautley from another app

Save a home screen in Settings › Looks. It keeps all your settings, the wallpaper and the widgets. It does not change which apps are hidden, or your towns for the weather and the world time.

If your look isn't saved when another app switches looks, it is kept as a look called **Before**. The next time replaces it, unless you give it another name.

## Modes and Routines
Looks and **Next wallpaper** are shortcuts of the app Cautley. Choose one as the action of a routine.

## Tasker, MacroDroid and other apps with plugins
Choose the plugin **Cautley**, then a look, a wallpaper, or light or dark.

## Intents
Turn on Settings › Looks › **Let other apps change Cautley**. Then send a broadcast to the package `app.cautley` with the action `app.cautley.CHANGE` and any of these extras:

| Extra | Says |
|---|---|
| `look` | The name of a look |
| `wallpaper` | `next`, `random`, or its name, which you see when you hold it in the wallpaper picker |
| `shade` | `Auto`, `Light`, `Dark` |
| `face` | `Stacked`, `Line`, `Hour`, `Dial`, `Words`, `Loose`, `Sun`, `Corner` |
| `type` | `Familjen`, `Hairline`, `Condensed`, `Serif`, `Wide`, `Tall`, `Dots`, `Bubble` |
| `fill` | `Solid`, `Outline`, `Glass`, `Window` |
| `tint` | `First`, `Second`, `Two`, `Four`, `Plain`, `Block`, `Hue` |
| `hue` | 0 to 360, for the tint `Hue` |
| `seconds` | `None`, `Punched`, `Full`, `Level`, `Woven`, `Tape`, `Travel`, `Perched`, `Rise`, `Weight`, `Shadow` |
| `day` | `None`, `Line`, `Between`, `Row`, `Week` |
| `behind`, `events`, `tasks`, `alarm`, `live`, `counts` | `on`, `off` |
| `hides` | 0 to 1, for how much of the clock may be behind something: 0.5 is the usual |
| `blur` | 0 to 4, for what is behind the clock |

```
adb shell am broadcast -p app.cautley -a app.cautley.CHANGE --es wallpaper next --es face Dial
```
