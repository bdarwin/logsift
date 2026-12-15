---
layout: guide
title: Compare in your program
description: Putting Logsift's comparison of two texts, two CSV tables or two folders in a Java Swing program of your own, with its actions, shortcuts and look.
---

# Compare in your program

Logsift's [comparison](diff.md) is a Swing component too: `logsift.ui.CompareView`. Put it in your own program to show what changed between two files or two folders, as a tab of Logsift does:

- **Two texts** side by side: changed, added and removed lines marked, a change copied from one side to the other and saved, times, numbers or IDs masked so two runs line up.
- **Two CSV or TSV tables**: rows matched by key columns wherever they are, changed values as old → new, columns left out, rows filtered, the differences exported.
- **Two folders or zips**, file by file: the same, different, only on one side; a pair compared with a double-click.

It picks by itself: CSV and TSV files are compared as tables, other files as text, folders and zips as folders. Logsift's own window uses the same component for its Compare tabs.

Read [Logsift in your own program](embedding.md) first: it says how to get the jars, and the comparison follows the same rules as the viewer.

![Two price tables compared in a plain window of another program, rows matched by their key, in Logsift's look](../screenshots/embedded-compare.png)

## Quick start

With the jars on the class path (all of `lib`), a complete program:

```java
import java.awt.BorderLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import javax.swing.*;
import logsift.theme.LogsiftTheme;
import logsift.ui.CompareView;
import logsift.ui.CompareViewActions;
import logsift.ui.CompareViewHost;
import logsift.ui.LogsiftContext;

public class CompareQuickStart {
    public static void main(String[] args) {
        Path left = Path.of(args[0]);                          // the older file (or folder)
        Path right = Path.of(args[1]);                         // the newer one
        Path home = Path.of(System.getProperty("user.home"), ".myapp", "logsift");

        // 1. Once per program: where Logsift keeps what it remembers
        LogsiftContext logsift = LogsiftContext.of(home);

        SwingUtilities.invokeLater(() -> {
            LogsiftTheme.install(false);                       // optional: Logsift's look

            // 2. The comparison, on the Swing thread: it reads and compares in the background
            CompareView compare = CompareView.builder(logsift)
                    .host(new CompareViewHost() {
                        @Override
                        public void openLine(Path file, long line) {
                            System.out.println("Open " + file + " at line " + line);   // your viewer here
                        }
                    })
                    .compare(left, right)
                    .build();

            // 3. Its commands in your menus; their keys work without them too
            CompareViewActions a = compare.actions();
            JMenu go = new JMenu("Go");
            go.add(a.nextDifference());                        // F7
            go.add(a.previousDifference());                    // Shift+F7
            go.add(a.find());
            go.add(new JCheckBoxMenuItem(a.chooseFiles()));
            JMenuBar bar = new JMenuBar();
            bar.add(go);

            JFrame frame = new JFrame("My app");
            JLabel status = new JLabel(" ");
            compare.addListener(new CompareView.Listener() {
                @Override
                public void statusChanged(CompareView view) {
                    frame.setTitle(view.title() + " - My app");
                    status.setText(view.statusText());
                }
            });
            frame.setJMenuBar(bar);
            frame.add(compare, BorderLayout.CENTER);
            frame.add(status, BorderLayout.SOUTH);
            frame.setSize(1300, 760);
            frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            frame.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosed(WindowEvent e) {
                    compare.close();                           // 4. Close what you open
                }
            });
            frame.setVisible(true);
        });
    }
}
```

Run it as the viewer's [quick start](embedding.md#quick-start), with Java 21 or newer:

```
java --enable-native-access=ALL-UNNAMED -cp "out:libs/logsift/*" CompareQuickStart prices-old.csv prices-new.csv
```

`./gradlew embedDemo` in Logsift's source has a **Compare** menu: two sample tables, two sample folders, or the file browsers to choose, each in a tab of a plain window, with **Open … at Line** going to the demo's own log viewer.

## The rules

1. **Swing thread.** Make, use and close the comparison on the Swing thread (`SwingUtilities.invokeLater`). Reading and comparing go on in the background; `isBusy()` says when, and listeners hear when it's done.
2. **One context per program**, the same as your viewers'. The comparison keeps only its view choices there (side by side, which rows to show, unchanged lines folded): nothing to Logsift's own settings.
3. **Close what you open.** `compare.close()` when its tab or window goes away: it stops reading and comparing and closes the files. Changes copied between two texts and not saved are dropped: `hasUnsavedChanges()` says whether to ask first.
4. **It only reads**, except when the person saves a text side (**Save Left**, **Save Right**) or exports the differences, each with a click of theirs.
5. **Use only the public types:** `CompareView`, `CompareViewActions` and `CompareViewHost`, with those of the [viewer](embedding.md#the-rules).

## Making one

```java
CompareView compare = CompareView.builder(logsift)
        .host(myHost)                    // optional: see "What it asks of your program"
        .compare(left, right)            // optional: without it, the file browsers to choose
        .near(Path.of("/data/exports"))  // optional: where the browsers start
        .chooser(true)                   // the default: the person may choose other files
        .build();
```

| Builder | What it does |
|---|---|
| `compare(left, right)` | Compares these two as soon as it's made: files or folders, the older one on the left |
| `near(folder)` | The folder the file browsers show first when nothing is given (default: the home folder and the disks) |
| `chooser(on)` | On (the default): a file browser on each side before the first comparison and behind **Choose Files**, and files can be dropped on it. Off: only what your program compares; `compare(left, right)` is then required |
| `host(host)` | What it may ask of your program |

A file in a zip is named as the zip's path followed by the path inside it (`/data/old.zip/export/prices.csv`), and a `.gz` file is read unpacked; Logsift unpacks them to a temporary copy, deleted when Java exits.

## Using it

| Method | What it does |
|---|---|
| `compare(left, right)` | Compares two other files or folders in place of what is shown. A table comparison keeps its keys and options for the next pair of tables |
| `compareAsText(left, right)` | Two files line by line, CSV ones too |
| `kind()` | `NONE` (choosing), `TEXT`, `TABLE` or `FOLDERS` |
| `left()`, `right()` | The files or folders compared, or null |
| `title()`, `statusText()` | "Compare: prices-old.csv ↔ prices-new.csv" (with • while a text has changes not saved), and what it found or why it couldn't compare, for your title and status bar |
| `isBusy()` | Reading or comparing now |
| `nextDifference(forward)` | The next or previous difference of a text or table; false when there is none that way |
| `focusFind()`, `findNext(forward)` | The comparison's own search (a text's find, a table's search in results, a folder's find a name); a text's next match |
| `hasChooser()`, `showChooser(on)`, `isChooserShown()` | The file browsers in the comparison's place, or the comparison again |
| `hasUnsavedChanges()` | A text side changed and not saved |
| `close()`, `isClosed()` | See the rules |

`addListener` hears `statusChanged` (other files compared, a comparison done, a file saved, or why two files couldn't be compared) and `closed`.

Everything else is on screen, as in Logsift: keys, **Not compared** columns, row conditions, the options, **Unified** or **Side by Side**, **Show**, **Export**, **Compare as Text** and **Compare as Table**; **Ignore**, **Mask**, **Fold Unchanged**, copying a change across, **Save Left** and **Save Right**; **Compare Contents** for folders. [Compare files](diff.md) explains each.

## Actions and shortcuts

`compare.actions()` gives its commands as Swing `Action`s, with a name, a tooltip, an icon and Logsift's shortcut: **Find…** (⌘F / Ctrl+F), **Find Next** (F3), **Find Previous** (Shift+F3), **Next Difference** (F7), **Previous Difference** (Shift+F7) and **Choose Files** (no key; on/off, so a `JCheckBoxMenuItem` shows whether the browsers are shown). On a Mac, ⌘G and ⇧⌘G work for Find Next and Find Previous too. The shortcuts work whenever the comparison has the focus, without being in any menu.

An action that can't do anything now is disabled: all of them before the first comparison, **Find Next** in a table or folder comparison, **Next Difference** for folders, **Choose Files** without a chooser, and all of them once it's closed.

## What it asks of your program

Give the builder a `CompareViewHost` and override what your program does. A feature whose method you don't override isn't offered (its menu item isn't shown, a double-click does nothing), unless the table says what happens without it.

| Method | What it offers |
|---|---|
| `openLine(file, line)` | **Open … at Line** on a text line or a table row, and a double-click on a row. `line` counts from 1; a file in a zip is named as above |
| `openFile(file)` | A folder comparison's **Open the Left File** and **Open the Right File**, and a double-click on a file that is on one side only |
| `compareFiles(left, right)` | A folder comparison's **Compare These Files** and a double-click on a pair, compared in a view of yours (a new tab, say), beside the folders. Without it, the pair is compared in this view, in the folders' place (**Choose Files** goes back to them) |

```java
CompareViewHost host = new CompareViewHost() {
    @Override
    public void openLine(Path file, long line) {
        myTabs.openLog(file).goToLine(line);       // a LogViewer of yours
    }

    @Override
    public void compareFiles(Path left, Path right) {
        myTabs.add(CompareView.builder(logsift).host(this).compare(left, right).build());
    }
};
```

## Look and feel

Like the viewer, it paints with your program's look and feel and never sets one. Added, removed and changed lines and rows take the `Logsift.diff.*` keys of [Logsift's look](theme.md), and under a look without them, Logsift's Classic colours, light or dark as the look is. It is tested under Logsift's look, light and dark, under FlatLaf's own light look, and under Swing's own Metal.

![Two texts compared in Logsift's dark look](../screenshots/embedded-compare-text.png)

Under a look other than FlatLaf, a few FlatLaf touches fall back to plain Swing: the search boxes have no grey hint inside, and buttons have that look's borders. **Compare** still turns to the accent colour when other files are chosen.

![Two tables compared under Swing's own look, Metal](../screenshots/embedded-compare-metal.png)

## Logsift's tools compare too

Your model or agent can compare the same files with Logsift's tools (`LogsiftTools`, or `logsift-mcp`): `compare_files` (tables by `keys`, with `leave_out`, `ignore_case`, `tolerance`, `where` and `ignore_row_order` as the view's options; texts with `ignore_spaces` and the masks), `compare_folders`, and `export_diff` (the differences saved to a new file, with changes allowed). See [Coding agents](agents.md#embedding-logsift-in-your-own-program).

## Troubleshooting

| What you see | Why, and what to do |
|---|---|
| `IllegalStateException` about the Swing thread | Build it in `SwingUtilities.invokeLater` |
| `IllegalStateException: Without the file browsers, say what to compare` | `chooser(false)` needs `compare(left, right)` |
| "… is a folder: choose a file in it" | One side is a folder and the other a file: give two files, or two folders |
| "Binary files: they differ" | Only text and tables are compared line by line; binary files are compared byte for byte |
| A table is compared in file order | No column (or few together) is a key in both files, or the person hasn't taken the key Logsift suggests yet: it suggests one, a click takes it |
| **Open … at Line** is missing | Your `CompareViewHost` doesn't override `openLine` |
| View choices show up in Logsift itself | The view uses `LogsiftContext.standard()`: use `LogsiftContext.of(yourFolder)` |
| The program doesn't end after its window closes | A comparison wasn't closed |
