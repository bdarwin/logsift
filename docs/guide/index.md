---
layout: guide
title: User guide
description: What each Logsift view shows, what its colours and numbers mean, and what to do about them.
---

# Logsift user guide

This guide explains what you see on screen in Logsift: each view, its columns, numbers, colours and buttons, and what to do about what it shows. Colours are always given with their name too, so you don't need to tell them apart to follow along.

New to Logsift? Start with [Opening logs](opening-logs.md) and [The log view](log-view.md). In the app, **Help → Documentation** opens this page.

## Logs

| Page | What it covers |
|---|---|
| [Opening logs](opening-logs.md) | Files, folders, zips, `.gz`, web addresses, WSL, piped output, and logs on a server over SSH/SFTP |
| [The log view](log-view.md) | Lines and columns, level colours, line numbers, the highlight bar, JSON and CSV, the tree of loggers, bookmarks, merged logs |
| [Split view and tabs](split-view.md) | Two tabs side by side or one above the other, Scroll Together by line or by time, and the tab menu: copy path, reveal, close others |
| [Find](find.md) | The find bar, Find All, several searches at once, searching within results |
| [Filters](filters.md) | Show, Hide and Mark filters, the formula, chips, level chips, stack traces, context lines, alerts |
| [Timeline](timeline.md) | The bar of lines over time, its colours, and picking a time range |
| [Insights and messages](insights.md) | Error bursts, new errors, silences, restarts, noise, known problems; top messages |
| [Metrics](metrics.md) | How long things took, things that never ended, numbers in messages and columns, the chart |
| [Profile](profile.md) | What each column of a table (a CSV file) holds, with a chart per column; filtering by a click |
| [Query](query.md) | SQL over a log or a table: counts, groups, time buckets, percentiles; read-only; results that go to their line |
| [Pivot](pivot.md) | A pivot table and chart of a table's rows, as in a spreadsheet: groups, sums, counts, averages, filters |
| [Exceptions](exceptions.md) | Exceptions grouped by root cause, the stack, opening your source code |
| [Requests](requests.md) | Following one request through a log, all open logs or a folder |
| [Compare files](diff.md) | Two CSV or TSV files as tables: rows matched by a key whatever their order, changed values as old → new |
| [Compare and merge](compare.md) | A bad run against a good one; several logs merged by time |
| [Folder search](folder-search.md) | Searching every file in a folder, inside zips and `.gz` files too |

## Java, Python and crashes

| Page | What it covers |
|---|---|
| [JVM connections](jvm.md) | Attaching to a JVM on this computer, over SSH or a JMX port; the bar that names a log's JVM; what each action costs a running service |
| [GC logs](gc.md) | The GC tab: every tile, finding, colour and chart, and the thresholds behind them |
| [Thread dumps](threads.md) | Findings (deadlocks, lock queues, stuck and busy threads), the thread list, state colours, timeline, compare |
| [Profiling and flame graphs](profiling.md) | What to measure, reading a flame graph and its colours, comparing runs |
| [Heap](heap.md) | Live heap histograms, heap dumps (what fills the heap, why it is alive, map, waste, classes), comparing dumps, dumps on a server |
| [From logs to code](code-links.md) | For agents: the deployed Java code at a stack frame or behind a log line, decompiled from the jar, and the same method on a branch of your repository |
| [Crash dumps](crash-dumps.md) | Windows dumps (`.dmp`, `.mdmp`) of any program and Java crash reports (`hs_err_pid`): what happened, the code to blame, every thread's stack, which threads may have caused it, what to try |

## Everything else

| Page | What it covers |
|---|---|
| [Settings](settings.md) | Every setting and where Logsift keeps its files |
| [Assistant](assistant.md) | Asking GitHub Copilot or Claude Code about the open logs and your services' logs, in its own tab: clickable lines, models and credits, what it's told, every chat kept and searchable, and an audit of what went wrong |
| [Coding agents](agents.md) | Letting GitHub Copilot, Claude Code and other agents ask Logsift about your logs; what is masked |
| [Logsift in your own program](embedding.md) | Logsift's log viewer as a Swing component in a Java program of your own: its context, actions and shortcuts, what it asks of your program, look and feel, and Logsift's tools on the same logs |
| [The assistant in your program](embedding-assistant.md) | Logsift's assistant as a Swing component beside the log viewer in a program of your own: who answers, where sign-in and chats are kept, consent, cost, what it asks of your program |
| [Compare in your program](embedding-compare.md) | Logsift's comparison of two texts, two CSV tables or two folders as a Swing component in a program of your own: making one, its actions and shortcuts, what it asks of your program, look and feel |
| [JVM views in your program](embedding-jvm.md) | Logsift's views of thread dumps, GC logs, profiles and heap dumps as a Swing component in a program of your own: making one, big heap dumps, its actions and shortcuts, what it asks of your program, look and feel |
| [Logsift's look in your own program](theme.md) | Logsift's look as a FlatLaf theme for any Swing program: the jar, one line to set it up, light and dark, its color keys, and changing them |
| [Forms in your own program](forms.md) | A grid to fill in as in a spreadsheet for any Swing program, in a jar beside Logsift's look: typed columns, rules and problems, rows in and out, the keys, copy and paste with spreadsheets |
| [Keyboard shortcuts](shortcuts.md) | All the keys, by area |
| [Troubleshooting and FAQ](troubleshooting.md) | Messages you may see, and what to do |

## Colours at a glance

Most views share a few colours:

- <span class="sw" style="background:#E5484D"></span> **red** means errors, or something bad (for example a GC pause of a second or more).
- <span class="sw" style="background:#F5A524"></span> **amber** means warnings, or something to keep an eye on.
- <span class="sw" style="background:#16A34A"></span> **green** means fine.
- <span class="sw" style="background:#2563EB"></span> **blue** or <span class="sw" style="background:#9CA3AF"></span> **gray** means for information only. Gray text in a log means lines your filters leave out, or lines shown only for context.

- <span class="sw" style="background:#6E56F8"></span> **violet**, in the Logsift look (**Settings → General → Look**), means the [assistant](assistant.md): what a model wrote or did. Nothing else is violet there, and errors are marked by a thin red tick at the left of the line and the level in red, rather than a tinted line.

Each page lists the exact colours of its view, in the Classic look. The Logsift look uses the same meanings in quieter shades of its own. Where dark mode uses other shades, the page says so.
