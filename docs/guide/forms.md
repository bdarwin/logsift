---
layout: guide
title: Forms in your own program
description: A grid to fill in as in a spreadsheet, for any Java Swing program, in a jar beside Logsift's theme. Typed columns, rules, copy and paste with spreadsheets, fill, undo and redo.
---

# Forms in your own program

Logsift's forms are a grid to fill in as in a spreadsheet, for any Java Swing program: a row per record, a column per field, each column with a type and rules. People type, paste from a spreadsheet, fill down and undo as they are used to; your program gets typed values back, and a list of what's wrong before it saves.

It is a jar of its own beside [Logsift's look](theme.md): `logsift-forms-<version>.jar`. It needs only the theme jar and FlatLaf, nothing else of Logsift.

![Services to configure in the grid, Logsift's look, light: three rows selected from host to port, a port out of range, an empty host and an unknown protocol marked with a red corner and underline, a red tick by their row numbers, and "3 problems" at the bottom](../screenshots/forms-light.png)

![The same grid in Logsift's dark look, with a protocol's choices open under its cell](../screenshots/forms-dark.png)

## Quick start

**1. Get the jars.** From `Logsift-<version>-any-java21.zip` on the [releases page](https://github.com/bdarwin/logsift/releases) (or `./gradlew distZip -PanyPlatform` in Logsift's source), take these five from its `lib` folder:

| Jar | What it is |
|---|---|
| `logsift-forms-<version>.jar` | The grid |
| `logsift-theme-<version>.jar` | Logsift's look, which the grid's colors come from |
| `flatlaf-3.7.2.jar` | FlatLaf |
| `flatlaf-fonts-inter-4.1.jar` | The Inter font |
| `flatlaf-fonts-jetbrains-mono-2.304.jar` | The JetBrains Mono font |

**2. Add them to your build.** The two Logsift jars aren't on Maven Central; FlatLaf and its fonts are. Gradle (Kotlin):

```kotlin
dependencies {
    implementation(files("libs/logsift-forms-1.5.2.jar", "libs/logsift-theme-1.5.2.jar"))
    implementation("com.formdev:flatlaf:3.7.2")
    implementation("com.formdev:flatlaf-fonts-inter:4.1")
    implementation("com.formdev:flatlaf-fonts-jetbrains-mono:2.304")
}
```

Maven: install the two jars with `mvn install:install-file` and add FlatLaf and the two font packages as usual. Plain `javac` and `java`: put the five jars on the class path.

**3. Use it.** A complete program: services to configure, a Save that says what's wrong first, and the grid's commands in the window's Edit menu:

```java
import java.awt.BorderLayout;
import java.util.List;
import java.util.Map;
import javax.swing.*;
import logsift.forms.GridActions;
import logsift.forms.LogsiftGrid;
import logsift.theme.LogsiftTheme;

public class FormsQuickStart {
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            LogsiftTheme.install(false);                      // Logsift's look; leave it out to keep yours

            LogsiftGrid grid = LogsiftGrid.builder()
                    .column("name").title("Service").key()    // text, required, each row's own
                    .column("host").title("Host").required()
                    .column("protocol").choice("TCP", "UDP", "HTTPS").defaultValue("TCP")
                    .column("port").number(1, 65535).required()
                    .column("enabled").checkbox().defaultValue(true)
                    .column("start").title("Start date").date()
                    .column("config").title("Config file").file()
                    .rows(List.of(Map.of("name", "orders-api", "host", "orders-01", "protocol", "HTTPS", "port", 8443)))
                    .build();
            grid.addGridListener(change -> System.out.println(change));

            JButton save = new JButton("Save");
            save.addActionListener(e -> {
                if (grid.hasProblems()) {                     // "orders-api, port: Must be from 1 to 65535"
                    JOptionPane.showMessageDialog(save, grid.problems().get(0).toString());
                    return;
                }
                for (Map<String, Object> row : grid.rows()) {
                    System.out.println(row);                  // {name=orders-api, host=orders-01, protocol=HTTPS, port=8443, ...}
                }
            });

            GridActions a = grid.actions();                   // the grid's commands, for your menus
            JMenu edit = new JMenu("Edit");
            edit.add(a.undo());
            edit.add(a.redo());
            edit.addSeparator();
            edit.add(a.cut());
            edit.add(a.copy());
            edit.add(a.paste());
            edit.add(a.fillDown());
            JMenuBar bar = new JMenuBar();
            bar.add(edit);

            JFrame frame = new JFrame("Services");
            frame.setJMenuBar(bar);
            frame.add(grid, BorderLayout.CENTER);
            frame.add(save, BorderLayout.SOUTH);
            frame.setSize(1100, 420);
            frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            frame.setVisible(true);
        });
    }
}
```

`./gradlew formsDemo` in Logsift's source shows a grid like this one (`-Pdark=true` for the dark look, `-Plook=metal` for Swing's own).

## Columns

`column(name)` starts a column; what follows it, until the next `column`, describes that one. The name is how your program knows the column (in `rows()`, `get`, `set`); `title(…)` is what its header shows. A column with no type is text.

| Type | Builder | Values in `rows()` | Typed or pasted, also read |
|---|---|---|---|
| Text | `text()` | `String` | As it is |
| Number | `number()`, `number(min, max)` with decimals | `Double` | `1,234.5`, `1.234,5`, `8 080`, `−5`, `1E3` |
| Whole number | `number(1, 65535)` (whole bounds), `integer()` | `Long` | `8,080` as 8080; `1.5` is marked, not rounded |
| Choice | `choice("TCP", "UDP")` | `String`, one of them | In any case: `udp` is `UDP` |
| Date | `date()`, or `date("dd.MM.yyyy")` to show them so | `LocalDate` | `2026-12-15`, the computer's own dates (`12/15/2026` in the US, `15.12.2026` in Germany), `15-Dec-2026`, `Dec 15, 2026`, a date with a time |
| Checkbox | `checkbox()` | `Boolean`, never null | `TRUE`, `yes`, `x`, `1` as ticked; `FALSE`, `no`, `0` and empty as not |
| File | `file()` | `java.nio.file.Path` | A path with quotes around it, as file managers copy them |

More for a column: `defaultValue(…)` for new rows, `width(characters)`, `decimals(places)` for how numbers show, and `readOnly()` for a column people see but don't change (your program still can). `locale(…)` on the builder sets how numbers and dates are read, the computer's by default. Dates show as `2026-12-15` unless the column says, so everyone in an office reads them the same way.

## Rules and problems

| Rule | Builder | What a cell that breaks it says |
|---|---|---|
| Required | `required()` | Required (a checkbox: Needs to be ticked) |
| A range | `number(min, max)` | Must be from 1 to 65535 |
| One of the choices | `choice(…)` | ‘SCTP’ isn't one of TCP or UDP |
| The type | every type | ‘80x’ isn't a number, ‘soon’ isn't a date (as 2026-12-15) |
| A key: required and unique | `key()`, one column | ‘orders-api’ is also in row 4 |
| Your own | `validate(rule, message)`, `validate(String.class, s -> …, message)` | Your message |

A key's values are compared as they are, with spaces at their ends left out. Your own rules are given values of the column's type, never an empty one; a rule that throws counts as no.

A value that breaks a rule isn't dropped: it stays in its cell, as typed or pasted, with a red corner and a red underline, its row gets a thin red tick by its number, and its tooltip says why. The line under the grid counts them ("3 problems"); a click on it goes from one to the next.

`grid.problems()` lists them, by row and then column, for your program to say or log before it saves; each `Problem` has the row, the column's name, the row's key and the message, and its `toString()` reads as "orders-api, port: Must be from 1 to 65535". `grid.hasProblems()` says whether there is any; `grid.problem(row, column)` gives one cell's.

## Rows in and out

| Method | What it does |
|---|---|
| `rows()`, `row(i)` | Every row, or one, as values by column name in the columns' order (copies) |
| `setRows(list)` | Replaces every row; nothing is left to undo |
| `addRow(map)`, `insertRow(i, map)`, `removeRow(i)` | Change rows as a person can, so a person can undo them |
| `get(row, column)`, `set(row, column, value)`, `text(row, column)` | One cell: its value, a new one, the text it shows |
| `rowCount()`, `columns()` | How many rows, and the columns' names |

Maps going in can have values of the column's type (an `Integer`, a `java.io.File`, a `java.util.Date` and an enum are taken too) or text, read as a person's typing is. A column missing from a map gets its default; names that aren't columns are left out. A value in `rows()` that couldn't be read as its column's type is the text as typed, a `String`; `problems()` lists it.

`addGridListener` hears every change to the rows, a person's and your program's, on the Swing thread after it is made: `GridChange` says what (`CELLS`, `ROWS_INSERTED`, `ROWS_DELETED`, or `RESET` after `setRows`), which rows and which columns. A paste that adds rows is heard as the rows inserted and then the cells.

Use the grid on the Swing thread.

## For the people using it

It works as a spreadsheet does. **Ctrl** is **⌘** on macOS.

| Keys | What they do |
|---|---|
| Typing | Starts editing the cell, replacing its value |
| **F2**, a double click | Edits the value as it is |
| **Enter**, **Shift+Enter** | Keeps the value and goes down, or up; after Tabs, Enter goes to the next row where the Tabs started |
| **Tab**, **Shift+Tab** | Keeps the value and goes right, or left (to the next row at the end) |
| Arrows | Move; while typing in a cell they keep the value and move (after **F2**, **←** and **→** move in the text) |
| **Esc** | Leaves the cell as it was |
| **Delete**, **Backspace** | Empty the selected cells |
| **Shift**+arrows, a drag | Select a range; a click on a row number or a column title selects the row or column |
| **Ctrl+C**, **Ctrl+X**, **Ctrl+V** | Copy, cut and paste ranges, here and with spreadsheets |
| **Ctrl+D**, **Ctrl+R** | Fill down, fill right |
| **Ctrl+Z**, **Shift+Ctrl+Z** or **Ctrl+Y** | Undo and redo: edits, pastes, fills, rows added and deleted |
| **Shift+Ctrl+=** (Ctrl++), **Ctrl+-** | Insert rows above the selection, delete the selected rows |
| **Space** | Ticks the selected checkboxes (or unticks them all when all are ticked); typing **y**, **x** or **1** ticks one, **n** or **0** unticks it |
| **Alt+↓**, **F4** | Shows a choice's list, or a file chooser |
| **Ctrl+;** | Today's date |

The **+** row at the bottom adds a row when something is typed, pasted or chosen in it. A choice's list narrows as you type: choices starting with what's typed first, then those containing it. A right click shows the same commands as a menu.

### Copy and paste with spreadsheets

Copy puts the selected cells on the clipboard as tab-separated text, the way spreadsheets do, so they paste into one as cells; checkboxes go as `TRUE` and `FALSE`. Paste takes the same from a spreadsheet: cells with line breaks or tabs in quotes, Windows line ends, and the line break after the last row.

- A single value pasted into a range fills the whole range.
- A block pasted into a range it fits a whole number of times fills it so (a row pasted into five rows fills all five).
- Otherwise the block goes at the selection's top left cell, adding rows as needed; columns past the last are left out.
- Each value is read as its column's type; one that can't be is kept and marked.

A paste is one step to undo, rows it added included.

## In your menus

`grid.actions()` gives the grid's commands as Swing actions, with their names and shortcuts: `undo()`, `redo()`, `cut()`, `copy()`, `paste()`, `fillDown()`, `fillRight()`, `clear()`, `insertRowAbove()`, `insertRowBelow()`, `deleteRows()`. Put them in your menus and toolbars; their shortcuts work in the grid without them. Undo and Redo are enabled only when there is something, and name it ("Undo Paste").

For your program's own copy and paste, `grid.selectionText()` gives the selection as Copy does, and `grid.paste(text)` pastes text as Paste does.

## Look and feel

The grid looks its best in [Logsift's look](theme.md), light or dark: cells on the sheet color, hairlines between them, the selection neutral with a dark edge (never violet: that's for AI), and red only for what's wrong. It reads its colors from the look and feel each time it paints, so `LogsiftTheme.install(dark)` switches it at once. In any other look and feel, Swing's own Metal included, it takes that look's table colors and mixes the rest from them:

![The grid in Swing's own look, Metal: the same services, the selection a light tint of Metal's own, problems still red](../screenshots/forms-metal.png)

It uses these keys of Logsift's look when they are set: `Logsift.level.error` for problems, `Logsift.muted` and `Logsift.faint` for titles, row numbers and folders, and `Logsift.raised` for the selected rows' numbers and columns' titles, besides the table's own `Table.background`, `Table.foreground` and `Table.selectionBackground`. [Changing the theme's colors](theme.md#changing-colors) changes the grid's too.
