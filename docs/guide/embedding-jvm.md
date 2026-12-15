---
layout: guide
title: JVM views in your program
description: Putting Logsift's views of thread dumps, GC logs, profiles and heap dumps in a Java Swing program of your own, with their actions, shortcuts and look.
---

# JVM views in your program

Logsift's views of a Java program's files are a Swing component too: `logsift.ui.JvmView`. Put it in your own program to explain the files a Java service leaves behind, as Logsift's tabs do:

- **Thread dumps** ([Threads](threads.md)): deadlocks, lock queues, stuck and busy threads first, then the threads grouped by pool or by stack, the threads over time across dumps, and what changed between two dumps.
- **A GC log** ([GC logs](gc.md)): how long the program stood still, the longest pauses and why, the heap over time, allocation, and what to try.
- **A profile** ([Profiling](profiling.md)): a Flight Recorder recording (`.jfr`) or collapsed stacks as a flame graph, with the methods that take the most, callers, and focus on one method.
- **A heap dump** ([Heap dumps](heap.md)): what fills the memory and what keeps it alive, the biggest objects, the map, the classes, wasted memory.
- **Two heap dumps compared**: what grew between them, and what holds the growth.

One view shows one of these at a time. It picks the kind from the file, as Logsift does when a file is opened, and can show another file in its place. Logsift's own window shows the same views in its tabs.

It reads files only: it never connects to a running JVM, never takes a thread dump or a heap dump, and never profiles. Your program gives it the files.

Read [Logsift in your own program](embedding.md) first: it says how to get the jars, and these views follow the same rules as the viewer.

![A heap dump explained in a plain window of another program, in Logsift's look: the leaking cache named, and the chain that keeps it alive](../screenshots/embedded-jvm.png)

## Quick start

With the jars on the class path (all of `lib`), a complete program:

```java
import java.awt.BorderLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import javax.swing.*;
import logsift.theme.LogsiftTheme;
import logsift.ui.JvmView;
import logsift.ui.JvmViewActions;
import logsift.ui.JvmViewHost;
import logsift.ui.LogsiftContext;

public class JvmQuickStart {
    public static void main(String[] args) {
        Path file = Path.of(args[0]);                          // a thread dump, GC log, .jfr or .hprof
        Path home = Path.of(System.getProperty("user.home"), ".myapp", "logsift");

        // 1. Once per program: where Logsift keeps what it remembers
        LogsiftContext logsift = LogsiftContext.of(home);

        SwingUtilities.invokeLater(() -> {
            LogsiftTheme.install(false);                       // optional: Logsift's look

            // 2. The view, on the Swing thread: it reads the file in the background
            JvmView jvm = JvmView.builder(logsift)
                    .host(new JvmViewHost() {
                        @Override
                        public void openLine(Path log, long line) {
                            System.out.println("Open " + log + " at line " + line);   // your viewer here
                        }
                    })
                    .open(file)
                    .build();

            // 3. Its commands in your menus; their keys work without them too
            JvmViewActions a = jvm.actions();
            JMenu menu = new JMenu("File");
            menu.add(a.open());
            menu.add(a.saveAs());                              // Shift+Ctrl+S
            menu.add(a.find());                                // Ctrl+F
            menu.add(a.compareWithAnotherDump());
            JMenuBar bar = new JMenuBar();
            bar.add(menu);

            JFrame frame = new JFrame("My app");
            JLabel status = new JLabel(" ");
            jvm.addListener(new JvmView.Listener() {
                @Override
                public void statusChanged(JvmView view) {
                    frame.setTitle(view.title() + " - My app");
                    status.setText(view.statusText());
                }
            });
            frame.setJMenuBar(bar);
            frame.add(jvm, BorderLayout.CENTER);
            frame.add(status, BorderLayout.SOUTH);
            frame.setSize(1300, 800);
            frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            frame.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosed(WindowEvent e) {
                    jvm.close();                               // 4. Close what you open
                }
            });
            frame.setVisible(true);
        });
    }
}
```

Run it as the viewer's [quick start](embedding.md#quick-start), with Java 21 or newer:

```
java --enable-native-access=ALL-UNNAMED -cp "out:libs/logsift/*" JvmQuickStart orders-gc.log
```

`./gradlew embedDemo` in Logsift's source has a **JVM** menu: sample thread dumps, a sample GC log, a sample profile, a heap dump of a small sample shop (made when you ask for it, by a JVM of its own) and two of them compared, each in a tab of a plain window, with **Show in Log** going to the demo's own log viewer.

## The rules

1. **Swing thread.** Make, use and close the view on the Swing thread (`SwingUtilities.invokeLater`). Files are read in the background; `isBusy()` says when, and listeners hear when it's done.
2. **One context per program**, the same as your viewers'. The view keeps its view choices there (how threads are grouped), and a big heap dump's index: nothing goes to Logsift's own settings or folder.
3. **Close what you open.** `jvm.close()` when its tab or window goes away: it stops reading, closes the files and removes a big heap dump's index.
4. **It only reads.** It saves a file only when the person asks (**Save As…** on thread dumps or a profile, to a file they choose). It never connects to a JVM, takes a dump or profiles: Logsift's [JVM connections](jvm.md) are in Logsift's own window, not in this component.
5. **Use only the public types:** `JvmView`, `JvmViewActions` and `JvmViewHost`, with those of the [viewer](embedding.md#the-rules).

## Making one

```java
JvmView jvm = JvmView.builder(logsift)
        .host(myHost)                   // optional: see "What it asks of your program"
        .open(Path.of("threads.txt"))   // optional: without it, a hint and Open…
        .chooser(true)                  // the default: the person may open other files
        .build();
```

| Builder | What it does |
|---|---|
| `open(file)` | Shows this file as soon as it's made, the view picked from the file: thread dumps (jstack, `jcmd Thread.print`, `kill -3` output, `jcmd Thread.dump_to_file` JSON, Python's), a GC log (Java 8 to 25, any collector), a profile (`.jfr`, or collapsed stacks: `frame;frame;frame 42` lines) or a heap dump (`.hprof`) |
| `open(file, kind)` | The same, as `THREADS`, `GC`, `PROFILE` or `HEAP_DUMP`, for a file whose start doesn't say what it is (a GC log after other lines, say) |
| `threadDump(name, text)` | Thread dumps your program has as text, named `name` |
| `compareHeapDumps(before, after)` | Two heap dumps of the same program compared; they are put in order by when they were taken |
| `chooser(on)` | On (the default): **Open…**, and **Compare with Another Dump…** on a heap dump, each with a file chooser. Off: only what your program gives; then one of the above is required |
| `host(host)` | What it may ask of your program |

## Using it

| Method | What it does |
|---|---|
| `open(file)`, `open(file, kind)` | Shows another file in place of what is shown |
| `showThreadDump(name, text)`, `compareHeapDumps(before, after)` | The same for thread dumps as text, and two heap dumps |
| `kind()` | `NONE` (nothing yet, a file that isn't one of these, or closed), `THREADS`, `GC`, `PROFILE`, `HEAP_DUMP` or `HEAP_COMPARE` |
| `files()` | The file shown, or the two dumps compared (the earlier first, once read); none for thread dumps given as text |
| `title()`, `statusText()` | "GC: gc.log", "Heap: shop.hprof", and what it found ("G1 · 264 pauses · stopped 59% of the time…"), what it is doing, or why it couldn't read a file, for your title and status bar |
| `isBusy()` | Reading now (or comparing two dumps) |
| `focusFind()` | The focus in the view's own search: the threads' search of names and stacks, the profile's highlight of methods, a heap dump's filter of classes; false for a GC log |
| `selectThread(name)` | Selects the thread a log names (a name a log cut short too: Spring Boot keeps the last 15 characters), in the dump shown or the newest; false when there is none |
| `save(file)` | Thread dumps as text (as jstack writes them; they open again here) or a profile as collapsed stacks; false for the other kinds |
| `hasChooser()` | See `chooser(on)` |
| `close()`, `isClosed()` | See the rules |

`addListener` hears `statusChanged` (a file read or why it couldn't be, progress, a new title) and `closed`.

Everything else is on screen, as in Logsift: the findings and their **Show … threads**, grouping, the state filter, the timeline and comparing dumps of a thread dump file; the GC tiles, findings, charts and every collection; the flame graph's zoom, **Callers**, focus on a method and the methods table; a heap dump's biggest objects, map, classes, wasted memory and **Why is it alive?**. The pages linked at the top explain each.

## Big heap dumps

A heap dump is read in the background, with a progress bar and **Cancel**. A dump bigger than a third of your program's memory gets its index on disk, in the `heap-index` folder of the context's folder (about the dump's size, plus 256 MB): the view says before it starts when there isn't room there. The index is removed when the view closes, and one left by a run that ended without closing its views is removed the next time a view of that context reads a dump. Give your program the memory a big dump needs: `-Xmx2g` reads a dump of 12 GB, slowly; more memory is quicker.

## Actions and shortcuts

`jvm.actions()` gives its commands as Swing `Action`s, with a name, a tooltip, an icon and Logsift's shortcut where it has one: **Open…**, **Find…** (⌘F / Ctrl+F), **Save As…** (⇧⌘S / Shift+Ctrl+S), **Compare with Another Dump…** and **Threads in the Dump**. The shortcuts work whenever the view has the focus, without being in any menu.

An action that can't do anything now is disabled: **Open…** and **Compare with Another Dump…** without a chooser, **Find…** on a GC log, **Save As…** on a GC log or a heap dump, **Compare with Another Dump…** and **Threads in the Dump** on anything but a heap dump read, **Threads in the Dump** without your host's `showThreads`, and all of them once it's closed.

## What it asks of your program

Give the builder a `JvmViewHost` and override what your program does. A feature whose method you don't override isn't offered (its button isn't shown, a click does nothing), unless the table says what happens without it.

| Method | What it offers |
|---|---|
| `openLine(file, line)` | A GC log's **Show in Log** on a finding, a click on a chart's point, a double-click on a collection or a kind of pause: the line (from 1) in your viewer |
| `showThreads(name, threadDump)` | A heap dump's **Threads** button and **Threads in the Dump**: the threads in the dump with their stacks, as thread dump text, for a view of yours. A heap dump doesn't record which locks threads hold, so there are no lock findings |
| `compareHeapDumps(before, after)` | **Compare with Another Dump…**, once the person has chosen the other dump: the two compared in a view of yours (a new tab, say), beside the dump. Without it, they are compared in this view, in the dump's place |

```java
JvmViewHost host = new JvmViewHost() {
    @Override
    public void openLine(Path file, long line) {
        myTabs.openLog(file).goToLine(line);       // a LogViewer of yours
    }

    @Override
    public void showThreads(String name, String threadDump) {
        myTabs.add(JvmView.builder(logsift).host(this).threadDump(name, threadDump).build());
    }

    @Override
    public void compareHeapDumps(Path before, Path after) {
        myTabs.add(JvmView.builder(logsift).host(this).compareHeapDumps(before, after).build());
    }
};
```

The GC view's **What do these mean?** opens the [GC logs](gc.md) page of this guide in the browser.

## Look and feel

Like the viewer, it paints with your program's look and feel and never sets one. Thread states, findings, charts and the flame graph take the `Logsift.*` keys of [Logsift's look](theme.md), and under a look without them, Logsift's Classic colours. It is tested under Logsift's look, light and dark, under FlatLaf's own light look, and under Swing's own Metal.

![Thread dumps explained in Logsift's dark look: two deadlocks, a lock queue, a busy thread and a full pool, with a blocked thread's stack](../screenshots/embedded-jvm-threads.png)

Under a look other than FlatLaf, a few FlatLaf touches fall back to plain Swing: the search boxes have no grey hint inside, and buttons have that look's borders.

![A GC log's heap over time under Swing's own look, Metal](../screenshots/embedded-jvm-gc.png)

![A profile as a flame graph, with the methods that take the most, in Logsift's look](../screenshots/embedded-jvm-profile.png)

## Logsift's tools read them too

Your model or agent can ask about the same files with Logsift's tools (`LogsiftTools`, or `logsift-mcp`): `analyze_threads` and `compare_thread_dumps`, `analyze_gc`, `analyze_profile` (with `method` and `focus` as the flame graph's **Only**, **Without** and **Callers of**) and `compare_profiles`, and for heap dumps `analyze_heap_dump`, `heap_why_alive`, `heap_objects`, `heap_waste`, `heap_classes`, `heap_map`, `heap_threads` and `compare_heap_dumps`. They read a big dump once for all the heap tools. See [Coding agents](agents.md#embedding-logsift-in-your-own-program).

## Troubleshooting

| What you see | Why, and what to do |
|---|---|
| `IllegalStateException` about the Swing thread | Build it in `SwingUtilities.invokeLater` |
| `IllegalStateException: Without a chooser, say what to show` | `chooser(false)` needs `open(file)`, `threadDump(name, text)` or `compareHeapDumps(before, after)` |
| "… isn't a thread dump, a GC log, a profile or a heap dump that Logsift can read" | Its start doesn't look like any of them: say which with `open(file, kind)`. A crash file (`hs_err_pid…`, `.dmp`) and logs open in Logsift's viewer instead |
| "There are no garbage collections in … that Logsift can read" | Not a GC log Logsift knows (Java 8 to 25, unified or not); the log's lines are kept as they are |
| A heap dump stops with "not enough room" | Its index needs disk in the context's folder: free some, or give the context a folder on a disk with room |
| **Show in Log** or **Threads** is missing | Your `JvmViewHost` doesn't override `openLine` or `showThreads` |
| View choices show up in Logsift itself | The view uses `LogsiftContext.standard()`: use `LogsiftContext.of(yourFolder)` |
| The program doesn't end after its window closes, or a heap index stays | A view wasn't closed |
