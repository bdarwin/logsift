---
layout: guide
title: Logsift in your own program
description: Putting Logsift's log viewer in a Java Swing program of your own, with its actions, shortcuts and look, and letting Logsift's tools see the same logs.
---

# Logsift in your own program

This page is for teams who want Logsift inside their own program: its tools for an assistant or model, its log viewer in a Java Swing window, its assistant beside it, its comparison of files and folders, and its views of thread dumps, GC logs, profiles and heap dumps. Start with [Quick start](#quick-start); the rest of the page is the reference.

## What you can use

| Part | For | How |
|---|---|---|
| **Logsift's tools** (search, filters, insights, thread and heap dumps, compare, and the rest) | Any program, any language | Start `logsift-mcp` and talk MCP over standard input and output: see [Coding agents](agents.md#embedding-logsift-in-your-own-program) |
| | A Java program | `LogsiftTools`, in the same process: see [Logsift's tools on the same logs](#logsifts-tools-on-the-same-logs) and [Coding agents](agents.md#embedding-logsift-in-your-own-program) |
| **The log viewer**: one log with its find bar, filters, timeline, bookmarks, Find results, insights, exceptions, metrics and query, as in a tab of Logsift | A Java Swing program | `LogViewer`: this page |
| **The assistant**: the chat where GitHub Copilot or Claude Code answers with Logsift's tools, citing lines in your viewers, with its chats, costs and audit | A Java Swing program | `AssistantView`: [The assistant in your program](embedding-assistant.md) |
| **Compare**: two texts side by side, two CSV or TSV tables with rows matched by key columns, or two folders file by file, as in a Compare tab of Logsift | A Java Swing program | `CompareView`: [Compare in your program](embedding-compare.md) |
| **JVM views**: thread dumps, a GC log, a profile (flame graph) or a heap dump explained, and two heap dumps compared, as in Logsift's Threads, GC, Profile and Heap tabs | A Java Swing program | `JvmView`: [JVM views in your program](embedding-jvm.md) |
| **Forms**: a grid to fill in as in a spreadsheet, with typed columns, rules, copy and paste with spreadsheets, fill, undo and redo; a jar of its own beside Logsift's look, without the rest of Logsift | A Java Swing program | `LogsiftGrid`: [Forms in your own program](forms.md) |

Logsift's own window uses the same log viewer for its log tabs, the same assistant, the same comparison and the same thread dump, GC, profile and heap views, so they behave the same as in Logsift.

![Logsift's log viewer in a plain window of another program, in Logsift's look](../screenshots/embedded-viewer.png)

## Quick start

**1. Get the jars.** Download `Logsift-<version>-any-java21.zip` from the [releases page](https://github.com/bdarwin/logsift/releases) (or build it: `./gradlew distZip -PanyPlatform`) and copy its `lib` folder into your project, for example as `libs/logsift`. Logsift isn't on Maven Central.

**2. Add them to your build.** Gradle (Kotlin):

```kotlin
dependencies {
    implementation(fileTree("libs/logsift") { include("*.jar") })
}
```

Maven: install `logsift-<version>.jar` and the other jars with `mvn install:install-file`, or use a repository of your own. Plain `javac`: `-cp "libs/logsift/*"`, and add `-proc:none` (one of the jars brings annotation processors your code doesn't need).

**3. Show a log, with the tools on it.** A complete program:

```java
import java.awt.BorderLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import javax.swing.*;
import logsift.embed.LogsiftTools;
import logsift.theme.LogsiftTheme;
import logsift.ui.LogViewer;
import logsift.ui.LogViewerActions;
import logsift.ui.LogViewerHost;
import logsift.ui.LogsiftContext;

public class QuickStart {
    public static void main(String[] args) {
        Path log = Path.of(args[0]);
        Path home = Path.of(System.getProperty("user.home"), ".myapp", "logsift");

        // 1. Once per program: where Logsift keeps what it remembers, and its tools for your model
        LogsiftContext logsift = LogsiftContext.of(home);
        LogsiftTools tools = LogsiftTools.builder()
                .home(home)
                .root(log.toAbsolutePath().getParent())        // folders the tools may read
                .approver((what, detail) -> askThePerson(what, detail))
                .client("my app")
                .build();

        SwingUtilities.invokeLater(() -> {
            // Logsift's look (true for dark), before the first window. Leave it out to keep your
            // program's own look: the viewer follows whichever look is set.
            LogsiftTheme.install(false);

            // 2. A viewer per log, on the Swing thread
            LogViewer viewer;
            try {
                viewer = LogViewer.opener(logsift)
                        .host(new LogViewerHost() {})          // override what your app can do
                        .open(log);
            } catch (java.io.IOException e) {
                JOptionPane.showMessageDialog(null, "Can't open " + log + ": " + e.getMessage());
                return;
            }
            viewer.shareWith(tools);                           // the tools see this log as "log:1"

            // 3. Its commands in your menus; their keys work without them too
            LogViewerActions a = viewer.actions();
            JMenu go = new JMenu("Go");
            go.add(a.find());
            go.add(a.goToLine());
            go.add(a.nextError());
            go.add(new JCheckBoxMenuItem(a.follow()));
            JMenuBar bar = new JMenuBar();
            bar.add(go);

            JFrame frame = new JFrame("My app");
            frame.setJMenuBar(bar);
            frame.add(viewer, BorderLayout.CENTER);
            frame.setSize(1100, 700);
            frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            frame.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosed(WindowEvent e) {
                    viewer.close();                            // 4. Close what you open
                    tools.close();
                }
            });
            frame.setVisible(true);
        });
    }

    static boolean askThePerson(String what, String detail) {
        return JOptionPane.showConfirmDialog(null, detail, "Allow: " + what + "?",
                JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION;
    }
}
```

**4. Run it** with Java 21 or newer:

```
java --enable-native-access=ALL-UNNAMED -cp "out:libs/logsift/*" QuickStart /var/log/orders/app.log
```

`--enable-native-access` lets DuckDB (the **Query** tab and the tools' SQL) load without a warning. Everything the viewer and the tools remember goes to `~/.myapp/logsift`, nothing to Logsift's own settings.

`./gradlew embedDemo` in Logsift's source shows a fuller example: actions in menus and a toolbar, Split placed in a split pane, and a button that asks the tools what they see. It uses Logsift's look; `./gradlew embedDemo -Plook=metal` shows the viewer in a program's own look instead, and `-Pdark=true` the dark look.

## The rules

1. **Swing thread.** Open, use and close viewers on the Swing thread (`SwingUtilities.invokeLater`). `openLater(path)` opens a file from a slow drive in the background and completes on the Swing thread.
2. **One context, one tools instance per program** (or per part of it that should keep its own bookmarks and filters). Give both the same folder, so bookmarks set by the tools show in the viewer.
3. **Close what you open.** `viewer.close()` when its tab or window goes away; `tools.close()` when your program ends. A viewer that isn't closed keeps following its file.
4. **Handle a file that can't be opened.** `open(path)` throws `IOException` (no such file, no permission).
5. **Ask the person.** The approver decides on thread dumps, heap dumps, servers and changes; without one, those are refused.
6. **Use only the public types** below. Everything else in the jars is Logsift's own and may change in any release.

| Type | What it is |
|---|---|
| `logsift.ui.LogsiftContext` | Where Logsift keeps what it remembers |
| `logsift.ui.LogViewer` | The log viewer, a `JPanel` |
| `logsift.ui.LogViewerActions` | Its commands as Swing `Action`s |
| `logsift.ui.LogViewerHost` | What it may ask of your program |
| `logsift.embed.LogsiftTools` | The tools, for your model |
| `logsift.ui.AssistantView`, `AssistantViewActions`, `AssistantViewHost` | The assistant, its commands, what it may ask of your program: see [The assistant in your program](embedding-assistant.md) |
| `logsift.ui.CompareView`, `CompareViewActions`, `CompareViewHost` | The comparison of texts, tables and folders, its commands, what it may ask of your program: see [Compare in your program](embedding-compare.md) |
| `logsift.ui.JvmView`, `JvmViewActions`, `JvmViewHost` | Thread dumps, GC logs, profiles and heap dumps explained, their commands, what they may ask of your program: see [JVM views in your program](embedding-jvm.md) |

Upgrade by replacing the whole `lib` folder with the one from the new zip; don't mix jars of two versions. The [changelog](https://github.com/bdarwin/logsift/blob/main/CHANGELOG.md) says what changed.

## What the jars are for

All of `lib` on the class path is simplest. If you keep it small:

| Jar | Needed for |
|---|---|
| `logsift-<version>.jar`, `logsift-heap-<version>.jar` | Logsift itself |
| `flatlaf`, `flatlaf-extras`, `jsvg` | The viewer's icons. FlatLaf is *not* installed as your look and feel |
| `logsift-theme-<version>.jar`, `flatlaf-fonts-inter`, `flatlaf-fonts-jetbrains-mono` | Logsift's look, a FlatLaf theme. Logsift's window uses it; the viewer doesn't install it, and your program can: see [Logsift's look in your own program](theme.md) |
| `quackjvm-core`, `quackjvm-agent` | Logsift's table and SQL helpers (the viewer won't open a log without them) |
| `duckdb_jdbc` | The **Query** tab and the tools' SQL. Without it, the rest works. The *any Java* zip's has it for every system |
| `jsch` | The tools' SSH (heap dumps, jars and JVMs on servers) |
| `vineflower` | The code tools (`code_for`, `log_origin`): decompiling a deployed jar's methods. Without it, the other tools work |
| `jackson-*`, `commonmark*`, `copilot-sdk*`, `jna`, `objenesis` | Logsift's [assistant](embedding-assistant.md); not needed for the viewer or the tools |

## A context: where it keeps what it remembers

The viewer remembers bookmarks, each file's filters and position, recent searches, log formats and view choices. Make a `LogsiftContext` once, for a folder of your program's, and give it to every viewer:

```java
LogsiftContext logsift = LogsiftContext.of(myAppFolder.resolve("logsift"));
```

Its view choices and recent searches go to `settings.properties` in that folder, never to the system's preferences. To keep them in your own preferences instead: `LogsiftContext.builder().home(folder).preferences(myNode).build()`.

Viewers of different contexts share nothing they remember: two programs, or two parts of one, each have their own bookmarks and filters. `LogsiftContext.standard()` is Logsift's own (`~/.logsift`): viewers with it share bookmarks and filters with the Logsift app.

## Opening a log

On the Swing thread (it throws `IOException` when the file can't be read):

```java
LogViewer viewer = LogViewer.opener(logsift)
        .host(myHost)                       // optional: see "What the viewer asks of your program"
        .open(Path.of("/var/log/orders/app.log"));
frame.add(viewer, BorderLayout.CENTER);
```

The first lines show at once, also for a file of many gigabytes; the rest is read in the background. A file on a slow network drive can take a moment to open: `openLater(path)` opens it in the background and gives a `CompletableFuture<LogViewer>`, completed on the Swing thread. The encoding is detected as in Logsift (`.charset(…)` sets it); UTF-16 logs are read through a UTF-8 copy. A zip or `.gz` has to be unpacked first. `open(document, path)` shows a `LogDocument` you opened yourself.

One viewer shows one log. To show another, open another viewer, as Logsift's window does with tabs.

## Using it

Line numbers start at 1, as on the screen.

| Method | What it does |
|---|---|
| `goToLine(line)`, `selectedLine()` | Select a line and scroll to it (waiting for it while the file is read); the selected line, 0 for none |
| `openFindBar(text)`, `findNext()`, `findPrevious()` | The find bar; the next or previous match of the find bar, or else of the selected Find All |
| `searchAll(query)` | Find All: every line with the text, listed below the log |
| `addFilter(text, FilterMode.SHOW / HIDE / MARK)`, `clearFilters()`, `setMatchingOnly(on)` | [Filters](filters.md) |
| `toggleBookmark()`, `nextBookmark(forward)`, `setBookmark(line, note)`, `bookmarkedLines()` | [Bookmarks](log-view.md) |
| `setFollow(on)`, `reload()`, `setWrap(on)`, `setFontSize(points)` | Following the end of a growing file, reloading, wrapping, the font size |
| `nextError(forward)` | The next or previous error line |
| `path()`, `lineCount()`, `isReading()`, `statusText()`, `positionText()` | What it shows, for your status bar |
| `openCopy()` | The same log in a second viewer, with the same filters and line (Logsift's **Clone to the Right**) |
| `close()` | Closes the log: stops its timers and background work, closes the file, remembers filters and position |

`addListener` hears what happens: `statusChanged` (for a status bar), `selectionChanged`, `alert` (new lines matched a filter with an alert on) and `closed`.

Close every viewer when it goes away (a closed tab, your window closing). Until then it follows its file as the file grows.

## Actions and shortcuts

`viewer.actions()` gives the viewer's commands as Swing `Action`s, with a name, a tooltip, an icon and Logsift's shortcut, for your menus and toolbars:

```java
LogViewerActions a = viewer.actions();
JMenu go = new JMenu("Go");
go.add(a.goToLine());                          // ⌘L / Ctrl+L
go.add(a.nextBookmark());                      // F2
view.add(new JCheckBoxMenuItem(a.follow()));   // on/off ones show their state
toolbar.add(a.find());
```

The actions: **Find…**, **Find Next**, **Find Previous**, **Go to Line…**, **Go to Time…**, **Next Error**, **Previous Error**, **Filters**, **Matching Lines Only**, **Clear All**, **Toggle Bookmark**, **Next Bookmark**, **Previous Bookmark**, **Follow (Tail)**, **Reload**, **Word Wrap**, **Bottom Panel** and **Split**, with the keys in [Keyboard shortcuts](shortcuts.md). Their shortcuts work whenever the viewer has the focus, without being in any menu; when they are also in your menus, each key still does its thing once. An action that can't do anything now is disabled: **Go to Time…** in a log without timestamps, **Next Bookmark** without bookmarks, **Split** when your program doesn't place copies, and all of them once the viewer is closed.

## What the viewer asks of your program

Some features need the program around the viewer: opening another file, a source file, settings, thread or GC analysis. Give the opener a `LogViewerHost` and override the methods for what your program does. **A feature whose method you don't override isn't offered**: its menu item, button or banner isn't shown, or its action is disabled.

| Method | What it offers |
|---|---|
| `openAt(file, line)` | Following a request into another log |
| `otherViewers()` | Following a request through your other open logs, and SQL joins with them in Query |
| `placeCopy(source, copy)` | **Split**: you place the second viewer (beside the first, in a split pane) and close it later |
| `openSource(viewer, className, fileName, line)` | **Open … in Editor** on a stack trace line, and the links in Exceptions |
| `askAssistant(viewer, question)` | **Ask the Assistant About This Line** |
| `analyzeThreadDumps`, `showThread` | The thread dump banner, **Show Thread … in Threads** |
| `analyzeGc`, `explainCrash`, `openHeapDump` | The GC log and crash report banners, **Open the Heap Dump** |
| `defineFormat`, `showSettings` | **Define Its Format…**, the format menu's settings items, **Which Numbers Count…** in Metrics |
| `searchInFolder(text)` | The find bar's folder button |
| `compareCsv(viewer)` | **Compare** on a CSV file |

```java
LogViewerHost host = new LogViewerHost() {
    @Override
    public void openAt(Path file, long line) {
        myTabs.openLog(file).goToLine(line);
    }

    @Override
    public void placeCopy(LogViewer source, LogViewer copy) {
        mySplitPane.setRightComponent(copy);
    }
};
```

## Look and feel

The viewer paints with your program's look and feel; it never sets one. It is tested under FlatLaf (light and dark) and under Swing's own Metal. Under a look other than FlatLaf, a few FlatLaf touches fall back to plain Swing: buttons have that look's borders, and the find box has no recent-searches button inside it (**↑** and **↓** in the box still step through recent searches).

The log's own colours follow the look: dark under FlatLaf's dark themes and under any look whose panels are dark. If your program knows better, say so with `LogViewer.setDarkMode(() -> myTheme.isDark())`, and call `LogViewer.themeChanged()` after switching themes without switching the look and feel. Like the look and feel, this holds for the whole program.

**Its colours are keys you can set.** The viewer takes each colour from a `Logsift.*` key of the look (`Logsift.log.background`, `Logsift.level.error`, `Logsift.selection`, `Logsift.match`, …); a key your look doesn't set gets Logsift's Classic colour, light or dark. So in your own look it looks as it always did, and you can change any of its colours with `UIManager.put("Logsift.log.background", new ColorUIResource(0x101418))` (then `LogViewer.themeChanged()`). Or use Logsift's own look, a FlatLaf theme in `logsift-theme-<version>.jar`, which sets them all: `LogsiftTheme.install(dark)`. The keys, and how to use the theme, are in [Logsift's look in your own program](theme.md). The viewer never installs it by itself.

## Logsift's tools on the same logs

When your program also gives a model Logsift's tools (`LogsiftTools`), let them see the logs on screen:

```java
LogsiftTools tools = LogsiftTools.builder().home(logsift.home()).build();
String handle = viewer.shareWith(tools);   // "log:1"
```

`list_open` then lists the log, and the tools read the viewer's own copy, with the line numbers on screen. It stays shared until the viewer closes. With the same home folder for both, bookmarks the tools set (with changes allowed) appear in the viewer within two seconds.

## What is shared by the whole program

These are one per Java program, not per context: the look and its light or dark colours; the font family and tab width (Logsift's defaults unless you change them); and Logsift's background threads, which are daemon threads that sit idle when no log needs them.

## Troubleshooting

| What you see | Why, and what to do |
|---|---|
| `UnsupportedClassVersionError` | Logsift needs Java 21 or newer |
| `NoClassDefFoundError` naming `com.formdev`, `quackjvm` or `logsift` | A jar is missing: put all of `lib` on the class path |
| The **Query** tab says DuckDB can't be loaded | `duckdb_jdbc` is missing, or it's another system's: use the one from the *any Java* zip |
| A warning about a *restricted method* when a log opens | Add `--enable-native-access=ALL-UNNAMED` to `java` |
| `javac` warns about annotation processors | Add `-proc:none` |
| The viewer stays empty, or Swing complains about the thread | It was opened off the Swing thread: use `SwingUtilities.invokeLater` |
| A key does nothing | The viewer has to have the focus (click into the log); the key isn't taken by a component of yours first |
| A menu item, button or banner you expected is missing | Your `LogViewerHost` doesn't override its method: see [What the viewer asks of your program](#what-the-viewer-asks-of-your-program) |
| Bookmarks or filters show up in Logsift itself | The viewer uses `LogsiftContext.standard()`, which is Logsift's own: use `LogsiftContext.of(yourFolder)` |
| The tools don't list the log | Call `viewer.shareWith(tools)` with the same `LogsiftTools`; the log's folder has to be under one of its `root` folders for the tools to read other files there |
| The tools refuse a thread dump, heap dump or server | No approver, or it said no |
| The program doesn't end after its window closes | A viewer or `LogsiftTools` wasn't closed |
