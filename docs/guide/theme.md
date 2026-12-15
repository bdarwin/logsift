---
layout: guide
title: Logsift's look in your own program
description: Logsift's look is a FlatLaf theme in a jar of its own. Use it in any Java Swing program, light or dark, switch it live, and change its colors.
---

# Logsift's look in your own program

Logsift's look is a [FlatLaf](https://www.formdev.com/flatlaf/) theme, light and dark, in a jar of its own: `logsift-theme-<version>.jar`. It needs only FlatLaf and FlatLaf's Inter and JetBrains Mono font packages, nothing else of Logsift, so any Swing program can use it, with or without [Logsift's log viewer](embedding.md).

What it looks like: a near-black window (soft gray in light mode) with the content on slightly lighter sheets; thin lines instead of borders and boxes; small, calm type in Inter, and JetBrains Mono for logs and code; rounded fields, buttons and chips. Both fonts come with it, so it looks the same on Windows, macOS and Linux.

![Logsift in its own look, dark: a log with its timeline and an error marked by a red tick, and the assistant beside it, in violet](../screenshots/theme-dark.png)

![The same look, light: a log as text, its error lines marked by a red tick and their level in red, and its kinds of messages below](../screenshots/theme-light.png)

## Quick start

**1. Get the jars.** From `Logsift-<version>-any-java21.zip` on the [releases page](https://github.com/bdarwin/logsift/releases) (or `./gradlew distZip -PanyPlatform` in Logsift's source), take these four from its `lib` folder:

| Jar | What it is |
|---|---|
| `logsift-theme-<version>.jar` | The theme |
| `flatlaf-3.7.2.jar` | FlatLaf |
| `flatlaf-fonts-inter-4.1.jar` | The Inter font |
| `flatlaf-fonts-jetbrains-mono-2.304.jar` | The JetBrains Mono font |

**2. Add them to your build.** The theme jar isn't on Maven Central; FlatLaf and its fonts are. Gradle (Kotlin):

```kotlin
dependencies {
    implementation(files("libs/logsift-theme-1.5.2.jar"))
    implementation("com.formdev:flatlaf:3.7.2")
    implementation("com.formdev:flatlaf-fonts-inter:4.1")
    implementation("com.formdev:flatlaf-fonts-jetbrains-mono:2.304")
}
```

Maven: install the theme jar with `mvn install:install-file` and add FlatLaf and the two font packages as usual. Plain `javac` and `java`: put the four jars on the class path.

**3. Use it.** A complete program, light or dark, switching at a click:

```java
import java.awt.BorderLayout;
import javax.swing.*;
import logsift.theme.LogsiftTheme;

public class ThemeQuickStart {
    private static boolean dark = true;

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            LogsiftTheme.install(dark);                       // before the first window

            JTextArea log = new JTextArea("""
                    09:00:41.517 ERROR payment timed out after 5,000 ms
                    09:00:42.554 INFO  order 10037 accepted
                    """);
            // the log's sheet and font, from the theme's keys: they follow a switch
            log.putClientProperty("FlatLaf.style",
                    "background: $Logsift.log.background; font: $Logsift.log.font");

            JButton mode = new JButton("Light");
            mode.addActionListener(e -> {
                dark = !dark;
                LogsiftTheme.install(dark);                   // every open window follows
                mode.setText(dark ? "Light" : "Dark");
            });

            JFrame frame = new JFrame("My app");
            frame.add(new JScrollPane(log), BorderLayout.CENTER);
            frame.add(mode, BorderLayout.SOUTH);
            frame.setSize(700, 400);
            frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            frame.setVisible(true);
        });
    }
}
```

## Setting it up

The theme is two FlatLaf look and feels, `logsift.theme.LogsiftDarkLaf` and `logsift.theme.LogsiftLightLaf`. Any of these works, on the Swing thread, before your first window:

| How | Light or dark |
|---|---|
| `LogsiftTheme.install(dark)` | Sets up the look and updates open windows: use it to switch, too |
| `LogsiftDarkLaf.setup()`, `LogsiftLightLaf.setup()` | As FlatLaf's own themes; call `FlatLaf.updateUI()` after it when windows are open |
| `UIManager.setLookAndFeel("logsift.theme.LogsiftDarkLaf")` | By class name, as any look and feel |
| `-Dswing.defaultlaf=logsift.theme.LogsiftDarkLaf` | Without code |

`LogsiftTheme.isInstalled()` says whether it is the current look. Switching between light and dark at run time is `LogsiftTheme.install(dark)` again; colors taken from `UIManager` while painting, or through `$Logsift.…` in a `FlatLaf.style`, follow at once.

## Its colors: the Logsift keys

Besides FlatLaf's own keys, the theme sets keys named `Logsift.*` for what FlatLaf has no key for: a log's sheet, level colors, the assistant's violet. Logsift's own views read them, and your code can too (`UIManager.getColor("Logsift.level.error")`). The main ones, also as constants in `LogsiftTheme`:

| Key | Constant | Dark | Light | For |
|---|---|---|---|---|
| `Logsift.chrome` | `CHROME` | <span class="sw" style="background:#08080A"></span> `#08080A` | <span class="sw" style="background:#F3F3F5"></span> `#F3F3F5` | The window around the sheets (also `Panel.background`) |
| `Logsift.log.background` | `LOG_BACKGROUND` | <span class="sw" style="background:#0E0E11"></span> `#0E0E11` | <span class="sw" style="background:#FFFFFF"></span> `#FFFFFF` | A log's sheet (also tables, lists and text) |
| `Logsift.panel` | `PANEL` | <span class="sw" style="background:#111114"></span> `#111114` | <span class="sw" style="background:#FFFFFF"></span> `#FFFFFF` | Side panels, such as the assistant |
| `Logsift.raised` | `RAISED` | <span class="sw" style="background:#1B1B1F"></span> `#1B1B1F` | <span class="sw" style="background:#EFEFF2"></span> `#EFEFF2` | Chips, a person's question |
| `Logsift.text` | `TEXT` | <span class="sw" style="background:#EDEDF0"></span> `#EDEDF0` | <span class="sw" style="background:#111114"></span> `#111114` | Text |
| `Logsift.muted` | `MUTED` | <span class="sw" style="background:#8E8E98"></span> `#8E8E98` | <span class="sw" style="background:#5F5F68"></span> `#5F5F68` | Secondary text, icons |
| `Logsift.faint` | `FAINT` | <span class="sw" style="background:#56565F"></span> `#56565F` | <span class="sw" style="background:#A0A0A9"></span> `#A0A0A9` | Hints, line numbers |
| `Logsift.hairline` | `HAIRLINE` | white at 6% | black at 7% | The thin lines between parts (also `Separator.foreground`) |
| `Logsift.level.error` | `ERROR` | <span class="sw" style="background:#FF6369"></span> `#FF6369` | <span class="sw" style="background:#E5484D"></span> `#E5484D` | Errors, and only errors |
| `Logsift.level.warn` | `WARN` | <span class="sw" style="background:#F1B44C"></span> `#F1B44C` | <span class="sw" style="background:#C27C0E"></span> `#C27C0E` | Warnings |
| `Logsift.ok` | `OK` | <span class="sw" style="background:#3DD68C"></span> `#3DD68C` | <span class="sw" style="background:#30A46C"></span> `#30A46C` | Fine |
| `Logsift.ai` | `AI` | <span class="sw" style="background:#9B8AFF"></span> `#9B8AFF` | <span class="sw" style="background:#6E56F8"></span> `#6E56F8` | The assistant: its icon, the ask box's button |
| `Logsift.ai.text` | `AI_TEXT` | <span class="sw" style="background:#B7AAFF"></span> `#B7AAFF` | <span class="sw" style="background:#5B43EE"></span> `#5B43EE` | Its tool names and the links it writes |
| `Logsift.ai.line` | `AI_LINE` | violet at 30% | violet at 30% | Its hairlines: the trail of its tool steps, the ask box's edge |
| `Logsift.match` | `MATCH` | <span class="sw" style="background:#433A10"></span> `#433A10` | <span class="sw" style="background:#FFEF9D"></span> `#FFEF9D` | Search matches: a soft yellow |
| `Logsift.selection` | `SELECTION` | <span class="sw" style="background:#18181B"></span> `#18181B` | <span class="sw" style="background:#F4F4F4"></span> `#F4F4F4` | A selected line: neutral, never a hue |
| `Logsift.log.font` | `LOG_FONT` | JetBrains Mono | JetBrains Mono | The font of logs and code |

The rest are grouped by what they color: `Logsift.log.*` (a log's gutter, stripes, current line), `Logsift.rule.*` (lines matched by the default highlight rules), `Logsift.diff.*` (comparisons: added, removed, changed), `Logsift.chart.*` (grids, axes and ten calm series colors), `Logsift.gc.*`, `Logsift.flame.*`, `Logsift.thread.*`, `Logsift.heat.*`, `Logsift.chat.*` and `Logsift.syntax.*`. All of them, with their values, are in [`LogsiftDarkLaf.properties`](https://github.com/bdarwin/logsift/blob/main/src/theme/resources/logsift/theme/LogsiftDarkLaf.properties) and [`LogsiftLightLaf.properties`](https://github.com/bdarwin/logsift/blob/main/src/theme/resources/logsift/theme/LogsiftLightLaf.properties). A fully transparent value (`#00000000`) means *none*: for example, error lines get no tint, only a tick in the gutter and the level in red.

## Violet means AI

Each color has one meaning. Red, amber and green mean only error, warning and fine. **Violet means AI**: the assistant, its tool steps, the links it makes to lines, the ask box, and anything a model wrote. Nothing else is violet: selection, focus, buttons, tabs and charts are neutral (FlatLaf's accent color is the text color), so a person can always tell what a model said from what the log says. Insights Logsift works out itself aren't violet. Keep to this when you add your own colors.

## Changing colors

The theme is a normal FlatLaf theme, so FlatLaf's ways of changing a theme work:

- **Before setting it up**, for the whole program: `FlatLaf.setGlobalExtraDefaults(Map.of("@accentColor", "#0EA5E9", "Logsift.match", "#5A4A00"))`. Values are written as in a properties file.
- **A properties file of your own**: put `LogsiftDarkLaf.properties` (and `LogsiftLightLaf.properties`) with the keys to change in a package of yours, say `com.myapp.themes`, and call `FlatLaf.registerCustomDefaultsSource("com.myapp.themes")` before setting up the theme.
- **After setting it up**: `UIManager.put("Logsift.level.error", new ColorUIResource(0xD03030))`. Setting the theme up again (a switch between light and dark) starts from the theme's values, so put it again after a switch.

One component: its `FlatLaf.style` client property, as in the quick start.

## Symbols Inter lacks

Inter has no ▾, ▸ or ✕, among a few others. The theme's labels and buttons draw a near one instead (⌄, ›, ×), so their text can keep them. Text you paint yourself: `LogsiftTheme.displayable(text, font)` gives the text to draw.

## With Logsift's log viewer

[Logsift's log viewer](embedding.md) never sets a look itself. In your own look it uses its Classic colors; under this theme it uses the theme's. Both ways, setting `Logsift.*` keys changes its colors; call `LogViewer.themeChanged()` after putting them.

## Forms in the same look

A second jar beside this one, `logsift-forms-<version>.jar`, is a grid to fill in as in a spreadsheet, in this look (or in your own): typed columns, rules, copy and paste with spreadsheets, fill, undo and redo. It needs only this jar and FlatLaf. See [Forms in your own program](forms.md).
