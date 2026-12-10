---
layout: guide
title: Logsift in your own program
description: Putting Logsift's log viewer in a Java Swing program of your own, with its actions, shortcuts and look, and letting Logsift's tools see the same logs.
---

# Logsift in your own program

A Java program can use two parts of Logsift:

- **Its tools** (search, filters, insights, thread and heap dumps, and the rest), called in the same process or over MCP: see [Embedding Logsift in your own program](agents.md#embedding-logsift-in-your-own-program) on the Coding agents page.
- **Its log viewer**, as a Swing component in your own window: one log with its find bar, filters, timeline, bookmarks, Find results, insights, exceptions, metrics and query, as in a tab of Logsift's window. This page is about the viewer.

Logsift's own window uses the same component for its log tabs.

![Logsift's log viewer in a plain window of another program, in Swing's own Metal look](../screenshots/embedded-viewer.png)

## What you need

Java 21 or newer, and these jars on the class path. They are all in the `lib` folder of Logsift's *any Java* zip (`Logsift-<version>-any-java21.zip` on the releases page, or `./gradlew distZip -PanyPlatform`); Logsift is not on Maven Central.

| Jar | Needed for |
|---|---|
| `logsift-<version>.jar`, `logsift-heap-<version>.jar` | Logsift itself |
| `flatlaf`, `flatlaf-extras`, `jsvg` | The viewer's icons. FlatLaf is *not* installed as your look and feel |
| `quackjvm-core`, `quackjvm-agent` | Logsift's table and SQL helpers (the viewer won't open a log without them) |
| `duckdb_jdbc` | The **Query** tab and the tools' SQL. Without it, the rest works |

The other jars in `lib` (SSH, the assistant's Copilot runtime, Markdown, JSON) are for parts of Logsift you don't get with the viewer. Putting all of `lib` on the class path is simplest.

## A context: where it keeps what it remembers

The viewer remembers bookmarks, each file's filters and position, recent searches, log formats and view choices. Make a `LogsiftContext` once, for a folder of your program's, and give it to every viewer:

```java
LogsiftContext logsift = LogsiftContext.of(myAppFolder.resolve("logsift"));
```

Its view choices and recent searches go to `settings.properties` in that folder, never to the system's preferences. To keep them in your own preferences instead: `LogsiftContext.builder().home(folder).preferences(myNode).build()`.

Viewers of different contexts share nothing they remember: two programs, or two parts of one, each have their own bookmarks and filters. `LogsiftContext.standard()` is Logsift's own (`~/.logsift`): viewers with it share bookmarks and filters with the Logsift app.

## Opening a log

On the Swing thread:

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

## Logsift's tools on the same logs

When your program also gives a model Logsift's tools (`LogsiftTools`), let them see the logs on screen:

```java
LogsiftTools tools = LogsiftTools.builder().home(logsift.home()).build();
String handle = viewer.shareWith(tools);   // "log:1"
```

`list_open` then lists the log, and the tools read the viewer's own copy, with the line numbers on screen. It stays shared until the viewer closes. With the same home folder for both, bookmarks the tools set (with changes allowed) appear in the viewer within two seconds.

## What is shared by the whole program

These are one per Java program, not per context: the look and its light or dark colours; the font family and tab width (Logsift's defaults unless you change them); and Logsift's background threads, which are daemon threads that sit idle when no log needs them.

## Try it

From Logsift's source, `./gradlew embedDemo` opens a plain window in Swing's Metal look with a sample log, the viewer's actions in its menus and toolbar, Split placed in a split pane, and a button that asks the tools what they see. `./gradlew embedDemo --args="/path/to/app.log"` opens your own log. It keeps everything in `build/embed-demo`.
