---
layout: guide
title: Coding agents
description: Letting GitHub Copilot and other coding agents ask Logsift about your logs, what they can and can't do, and what is masked.
---

# Coding agents

To ask Copilot about your logs inside Logsift's own window instead, see the [Assistant](assistant.md).

A coding agent such as GitHub Copilot can ask Logsift about your logs. You ask in the agent's chat, for example *"why is orders.log full of timeouts?"*. The agent calls Logsift, and Logsift reads the file on your computer and answers with short summaries and line numbers, never whole files. The agent can then search and read the lines around what it found.

It works with GitHub Copilot in VS Code, Visual Studio and JetBrains IDEs, with Copilot CLI, and with any other agent that supports MCP (the Model Context Protocol).

## Setting it up

1. Open **Settings → Agents**.
2. Choose your agent in the **Agent** list. Under it, Logsift says where the setup goes and shows it, with the path of `logsift-mcp` on this computer filled in.
3. Click **Copy** and paste it into the agent's MCP settings. Merge it with what is already there.
4. VS Code: choose **Agent** mode in Copilot Chat. Logsift's tools are under the tools button. Copilot CLI: start `copilot` again.

`logsift-mcp` comes with Logsift:

| System | Where |
|---|---|
| Windows | next to `Logsift.exe` |
| macOS | `Logsift.app/Contents/MacOS/logsift-mcp` |
| Linux | `bin/logsift-mcp` |
| The zip for any Java | `bin/logsift-mcp` |

A Logsift run from a source build has no `logsift-mcp`, so the tab says so and **Copy** is off.

Other agents: add a local (stdio) MCP server called `logsift` that runs `logsift-mcp`, with no arguments.

**Without installing Logsift:** with Node.js on the computer, `npx -y logsift-mcp` runs the same server. It's listed in the MCP Registry as `io.github.bdarwin/logsift`, so VS Code's **MCP: Browse MCP Servers** finds it. Its first start downloads Logsift for your system from the GitHub release (about 150 MB, Java included), checks it against the release's checksums and keeps it in `~/.logsift/mcp-runtime`. Run `npx -y logsift-mcp --version` once beforehand, so your agent's first start isn't slow. Behind an office proxy, set `HTTPS_PROXY`.

```json
{ "servers": { "logsift": { "command": "npx", "args": ["-y", "logsift-mcp"] } } }
```

## GitHub Copilot CLI

1. Add Logsift with one command in a terminal, giving the path of `logsift-mcp` after `--` (see the table above; **Settings → Agents** shows it):

   ```sh
   # macOS
   copilot mcp add logsift -- /Applications/Logsift.app/Contents/MacOS/logsift-mcp
   # Linux (.deb; from the .tar.gz it is Logsift/bin/logsift-mcp where you unpacked it)
   copilot mcp add logsift -- /opt/logsift/bin/logsift-mcp
   # Windows (PowerShell; the installer puts Logsift in your own AppData folder)
   copilot mcp add logsift -- "$env:LOCALAPPDATA\Logsift\logsift-mcp.exe"
   ```

   Or, by hand: open **Settings → Agents**, choose **GitHub Copilot CLI**, click **Copy**, and paste it into `~/.copilot/mcp-config.json` (on Windows `%USERPROFILE%\.copilot\mcp-config.json`). If the file already lists other servers, add `"logsift": {…}` next to them inside `"mcpServers"`. In this file, a Windows path has each `\` written twice (`"C:\\Users\\you\\…"`). **Copy** does that for you.

   ```json
   {
     "mcpServers": {
       "logsift": {
         "type": "local",
         "command": "/Applications/Logsift.app/Contents/MacOS/logsift-mcp",
         "args": [],
         "tools": ["*"]
       }
     }
   }
   ```
2. Check it: `copilot mcp list` lists **logsift**, and `copilot mcp get logsift` shows its command.
3. Start `copilot` (start it again if it was running).
4. Ask in plain words, naming the file:
   - *What went wrong in ~/logs/orders.log last night?*
   - *Why did orders fail last night?* (with [your log locations](#where-your-logs-are) described)
   - *Group the exceptions in /var/log/app/app.log and tell me which started after 10:00.*
   - *Is the GC in ~/gc.log healthy?*
   - *Why did the JVM crash? ~/crash/hs_err_pid31337.log*
   - *Explain the crash in C:\dumps\orders-service.dmp: which thread crashed and what were the others doing?*

The first time it uses a Logsift tool, Copilot CLI asks whether to allow it; choose to allow it for the session (or always). Logsift's tools only read. To skip the question, start it with `copilot --allow-tool=logsift`.

To remove it: `copilot mcp remove logsift`.

If logsift isn't listed, or its tools fail:
- The path in `command` is wrong. Run it in a terminal: `logsift-mcp --version` should print the version.
- The file isn't valid JSON. A missing comma between two servers is the usual cause.
- **What Agents Asked…** (below) stays empty until the agent calls a tool. Each call is listed there.

## When MCP servers are blocked: the skill

Some companies block MCP servers in their agents. Agents that support *skills* (GitHub Copilot CLI, Copilot in VS Code, Claude Code, and others) can use Logsift without one: the skill tells the agent to run `logsift-mcp` in its terminal, one tool at a time. The tools, the masking, the folders agents may read and **What Agents Asked…** are the same as with MCP.

1. Open **Settings → Agents** and choose **A skill, where MCP servers are blocked** in the **Agent** list.
2. Click **Install for Me**. Logsift saves the skill as `~/.copilot/skills/logsift/SKILL.md`, where Copilot CLI and VS Code look for your skills.
   - Claude Code: click **Copy** and save it as `~/.claude/skills/logsift/SKILL.md`.
   - For a whole project: save it as `.github/skills/logsift/SKILL.md` in the project. It names the path of `logsift-mcp` on your computer, so each person's may differ.
3. Start the agent again, and ask as you would with MCP: *What went wrong in ~/logs/orders.log last night?* The agent asks before it runs a command; allow `logsift-mcp`.

From a terminal, `logsift-mcp skill` prints the skill and `logsift-mcp skill --install` saves it (`--install FOLDER` saves it in `FOLDER/logsift/`).

The skill says where your logs are: the services you described in [Log Locations for Agents](#where-your-logs-are), each with its folders, kinds of files, time zone and notes. Their names are in the skill's description too, so the agent uses the skill for *Why did orders fail last night?* without a path. When you change the locations, Logsift saves the installed skill again. A copy you saved elsewhere by hand needs **Copy** again. With no locations described, the skill tells the agent how you can describe them.

![Settings → Agents with the skill chosen: what it is, and Install for Me](../screenshots/agents-skill.png)

The agent runs commands like these (you can too):

```sh
logsift-mcp run insights log=~/logs/orders.log
logsift-mcp run search log=~/logs/orders.log query="timed out" limit=20
logsift-mcp run read_lines log=~/logs/orders.log from=1200 count=40
logsift-mcp tools                # the tools
logsift-mcp tools search         # one tool's arguments
logsift-mcp prompt investigate problem="orders failing since 10:00"
```

- Arguments are `name=value`, the same names as the [tools](#what-the-agent-can-ask) take.
- For values with quotes in them, such as SQL, or with letters outside English, write the arguments as JSON to a file and add `--args FILE`: `logsift-mcp run query --args args.json`. Or give the JSON on standard input and add `-`.
- On Windows the skill's commands are for PowerShell (`& "…\logsift-mcp.exe" run …`); they work in Windows PowerShell 5.1, PowerShell 7 and, without the `&`, in `cmd`. Logsift writes its own symbols as plain text there (`<masked:secret>`, `"`, `->`), because PowerShell reads a program's output in the console's old code page. If text from your logs shows as `?`, run `[Console]::OutputEncoding = [Text.Encoding]::UTF8` first.
- The answer goes to standard output. A mistake goes to standard error, with exit code 1 (the tool refused: a wrong path, a folder agents may not read) or 2 (a wrong command: an unknown tool or argument).
- Each run stands alone, so a log is named by its path (or a name from [Where your logs are](#where-your-logs-are)) every time. Slow work, such as a first look at a multi-GB log, is waited for.
- `~` is your home folder, even inside quotes.

## Where your logs are

Without help, an agent needs a path in every question. Tell Logsift where each service writes its logs, and ask *"why did orders fail last night?"*: the agent calls `list_logs`, sees that `orders` writes `app.log` (the application log, with 14 rotated copies) and `gc.log` in `/var/log/orders`, and opens the right file itself.

![Log Locations for Agents: a service, its folder, its logs found and described, and what an agent sees](../screenshots/log-locations.png)

Open **File → Log Locations for Agents…** (it starts from the log you are looking at), **Describe for Agents…** in a folder's tab, or **Log Locations…** under Settings → Agents:

1. **Add Folder…** and choose the folder a service writes its logs to. Logsift names the service after the folder (the one above a `logs` folder: `/srv/orders/logs` is *orders*).
2. **What it is**: one line, such as *Order service: takes orders from the shop and charges cards*.
3. **Its logs**: Logsift finds the files in the folder (and its subfolders, three deep), puts each log together with its rotated copies (`app.log`, `app.log.1`, `app.2026-10-27.log.gz` are one log), and guesses what each holds (*Java GC log*, *CSV: order_id, placed_at, amount*, *Log (logback format)*, *Java crash report*). The guesses are gray. Click one to say it better, for example *Application log: one line per order, errors with stack traces*, or **Use the Guesses** to keep them.
4. **Times in**: the time zone of the times in its logs, if it isn't this computer's.
5. **Its JVMs** (also **JVM → JVM Connections (SSH, JMX)…**; **Add JVM** at the bottom left keeps one with no folder of logs): where the service's JVM runs, so the assistant can take a thread dump or a heap histogram after you say yes. **Add** a row: what it runs (`orders.jar`, `com.acme.App`), how it's reached (**This computer**, **SSH** with `user@host` or `host:port`, or a **JMX port** like `prod-7:9010` or `monitor@prod-7:9010`). Never a password: the list may be shared, and Logsift asks for one when it's needed.
6. **Notes**: anything an agent should know, such as *payment timeouts before 06:00 are the nightly maintenance*.
7. **An agent sees** shows exactly what `list_logs` will answer.

Agents read only the folders allowed under **Folders agents may read** (your home folder unless you chose others). If a service's folder is outside them, a bar says so, and **Let Agents Read Them** adds it.

**Saved in** chooses where the service is kept:

- **My list**: `~/.logsift/logs.json`, for you.
- **A project's folder…**: `.logsift/logs.json` in that project. Commit it, and your team's agents know the logs too. Its folders may be relative to the project (`build/logs`). When an agent is started in that project (or below it), it reads this list as well. A service in the project's list wins over one of the same name in yours.

### Sharing with your team

The lists are written to work on other computers:

- A folder inside the project is saved relative to it (`build/logs`).
- A folder in your home folder is saved as `~/…`.
- A folder can name environment variables, each computer filling in its own: `${LOG_DIR}/orders`, or `${ORDERS_LOGS:-/var/log/orders}` with a default. A folder whose variable isn't set on a computer is skipped there.

Three ways to share:

- **Commit the project's list**: choose **Saved in → A project's folder…** and commit `.logsift/logs.json`. Everyone who starts an agent in that project gets it.
- **Share → Copy as Text** (or **Copy All as Text**) and send it in a chat or an email. The one who gets it chooses **Share → Paste Services**.
- **Share → Export to a File…** and **Import a File…**: a `logs.json` to put on a wiki or a shared drive. Importing a service with the same name as one you have replaces yours.

`logsift-mcp --logs FILE` reads one more list, for example one on a shared drive. The lists are read again on each call, so changes count at once.

The file is plain JSON, if you prefer to write it by hand:

```json
{
  "services": [
    {
      "name": "orders",
      "description": "Order service: takes orders from the shop and charges cards",
      "folders": ["/var/log/orders"],
      "files": [
        { "pattern": "app*.log*", "description": "Application log: one line per order, errors with stack traces" },
        { "pattern": "gc*.log", "description": "GC log (G1)" }
      ],
      "timeZone": "UTC",
      "notes": "Payment timeouts before 06:00 are the nightly maintenance."
    }
  ]
}
```

## What the agent can ask

| Tool | What it does |
|---|---|
| **guide** | How to use the tools: which tool for which question, the order to call them in, an example call for every tool and the mistakes to avoid. Small models do much better after reading it |
| **list_logs** | Your services and where their logs are (see [Where your logs are](#where-your-logs-are)): each kind of log with what it holds, rotated copies counted together, sizes and when they last changed |
| **open_log** | Opens a log (also a `.gz` file, a file inside a zip, or a web address, downloaded once to Logsift's temporary folder), by its path or by a name from `list_logs` (`orders/app` opens the newest `app.log`), and gives back a short name for it (`log:1`), its format, size, line count and time range |
| **list_open** | The logs open so far |
| **insights** | What happened in the log, most important first (error bursts, new errors, restarts, known problems) |
| **exceptions** | Exceptions grouped by root cause, with counts and where they first and last appear |
| **search** | Lines that match a text or regex, in a range of lines if asked |
| **read_lines** | Lines from a line number on, or around a time (`at`): what another log was doing when a line was written |
| **filter** | Keeps only some lines, as the [Filters](filters.md) panel does, with the same engine: lines with any of some words (`show`), without others (`hide`), or a combination (`terms` with a `formula` like `(A OR B) AND NOT C`); only some levels; a time range (`from_time`, `to_time`); rows whose column matches (`status = 500`); lines of context; stack traces kept with their entry. The count, then the lines, with `Next: from_line=N` for more |
| **timeline** | Lines, errors and warnings per time bucket (`5m`, `1h`, or chosen to fit), and with `query` or `level` the matching lines too, as the [timeline](timeline.md) shows them. Names the busiest bucket and the one with most errors, with their first lines: when a problem started |
| **follow** | A growing log, like `tail -f`: the last lines and `after_line=N` first, then what was added after that line, waiting up to 60 seconds for more. Says when the file was replaced or emptied (rotated) and starts again from line 1 |
| **show_entry** | One entry in full, as the Details pane shows it: the line with the lines that belong to it (a stack trace, a wrapped message), the fields its format reads, and JSON in it laid out |
| **list_files** | What's in a folder (with its subfolders) or a zip (zips in zips too), as the folder and zip tabs show it: each file's path, size, last change, what it is (log, table, GC log, thread dump, crash file, heap dump, profile) and which tool reads it. `pattern` like `*.log` or `**/gc/*.log`; newest or largest first |
| **top_messages** | The most frequent messages, with numbers replaced by placeholders |
| **metrics** | How long things took, and numbers in messages |
| **query** | A read-only SQL query over a log (the table `log`: line, time, level, logger, message, text…) or a CSV/TSV file (the table `t`): exact counts, groups, time buckets, percentiles. A big table comes from the app's cache, reading only the columns the query names. `tables` adds other CSV files, each named after its file (`customers.csv` → `customers`), to join with. See [Query](query.md) |
| **query_examples** | Queries to start from, made for the file's columns: the Query tab's **Examples**, with those for wide tables (`COLUMNS('^cpu_[0-9]+$')`) |
| **profile_columns** | Each column of a table, or of a log with columns, as the [Profile](profile.md) tab: its kind, filled and empty values, how many differ, the range of numbers or times, and the most frequent values. Gives the exact column names `pivot` and `query` need |
| **merge_tables** | Two or more CSV/TSV files as one table, as File → Merge does for tables: columns matched by name, a `source` column for each row's file, in time order when every file has times. A temporary copy in Logsift's folder, never next to your files, to use with `query`, `pivot` and `profile_columns` |
| **pivot** | Pivot a table (CSV/TSV) or a log's columns, as the Pivot tab: rows by fields (`host`, `time:hour`), columns by another, values like `count`, `sum(ms)`, `p95(ms)`, `sum(cpu_*)`, filters and percentages. See [Pivot](pivot.md#for-coding-agents) |
| **search_folder** | Every file in a folder that contains a text, inside zips and `.gz` files too; give a service's name to search all its folders |
| **analyze_gc** | Explains a GC log: pauses, time stopped, heap after collections, and what to tune |
| **analyze_threads** | Explains thread dumps: deadlocks, lock queues, stuck and busy threads |
| **follow_request** | One request, trace or order id through a log, several logs or a service's folders: its lines in time order, the threads, the errors, the longest wait |
| **merge_logs** | Several logs merged by time into one (a temporary copy, never next to your files), to search and query together |
| **analyze_profile** | A profile (a `.jfr` recording or collapsed stacks): the hottest methods, your own code's share, the hottest stacks. With `method`, as the flame graph's **Only**, **Without** and **Callers of**: only the stacks through that method, all the others (`focus=without`), or who calls it (`focus=callers`) |
| **compare_files** | Two files (paths, open logs or web addresses): CSV/TSV as tables matched by a key (added, removed and changed rows, old → new), only the rows `where` says if asked (`region = EU and amount > 100`), columns left out (`leave_out`) and rows in any order (`ignore_row_order`) if asked, anything else line by line (times, numbers or IDs masked if asked) |
| **compare_folders** | Two folders or zips, file by file: the same, different, only on one side |
| **compare_logs** | A bad run against a good one, by kinds of message: new, gone, much more or less often |
| **merge3** | A three-way merge (base, yours, theirs), as in [Compare](diff.md): the conflicts, numbered, with each side's lines. Only reads |
| **analyze_crash** | Explains a crash file: a Windows dump (`.dmp`, `.mdmp`) or a Java `hs_err_pid` file. What happened, the code to blame, the crashed thread's stack, what other threads and libraries may have caused it, and what to try |
| **crash_threads** | The threads of a crash file with their stacks, threads with the same stack together; filter by name, state or function |
| **crash_modules** | The DLLs or shared libraries loaded in the crashed process, with versions and paths |
| **list_jvms** | The JVMs to look into: where you said each service's JVM runs (**Its JVMs**), and those running on this computer, each with a handle (`jvm:1`) |
| **thread_dump** | A thread dump of a running JVM, **after you say yes**: its threads by state, deadlocks, who blocks whom, the biggest groups doing the same. The whole dump becomes a log to read |
| **heap_histogram** | A running JVM's objects counted by class, **as you allow** (asked by default), without a full GC: what takes the memory. Refused on a heap bigger than you allow (8 GB) |
| **heap_dump** | A heap dump (`.hprof`) of a running JVM, **asked every time** (or never, as you choose), saved in `~/.logsift/heap-dumps` for `analyze_heap_dump`. Refused on a heap bigger than you allow, or without room for it |
| **analyze_heap_dump** | Explains a heap dump file (`.hprof`) as the [Heap Dump tab](heap.md) does: what fills the memory in sentences, the chain of references that keeps it alive, memory that isn't strongly reachable or is wasted on copies and empty collections, the biggest classes. Objects come with ids (`obj:52810`) for the tools below. A big dump takes a while: the agent is told to ask again; it is read once for all the heap tools. Logsift reads dumps you have; it never takes one |
| **heap_why_alive** | Why an object of a heap dump is alive, as **Why is it alive?** shows it: the shortest chain of references from a GC root, the reference to cut, and who holds it. For an object id, or the biggest object of a class |
| **heap_objects** | The biggest objects of a heap dump, or what one object holds, biggest first, with their ids to go deeper; a page at a time |
| **heap_waste** | A heap dump's wasted memory, as its tab shows it: copies of the same strings and empty or mostly empty collections, where they are kept, a sample of each |
| **heap_classes** | A heap dump's classes: objects, size and what they hold (retained), filtered by name and sorted |
| **heap_map** | The [map](heap.md#map) of a heap dump, or of what one object holds, in words: nested boxes, biggest first, three levels deep |
| **heap_threads** | The [threads](heap.md#threads) in a heap dump, explained as `analyze_threads` explains a thread dump, then their stacks: what the program was doing when the dump was written (an `OutOfMemoryError`'s, say) |
| **compare_heap_dumps** | Two heap dumps of the same program taken some time apart, as the Heap compare tab: what grew and what keeps it alive (a static field, a cache, a collection), then each class's objects and bytes before and after. How agents find a memory leak |
| **compare_histograms** | The quick leak check: two heap histograms some minutes apart (from `heap_histogram`, `jcmd GC.class_histogram` or `jmap -histo`), the classes that grew most and those that shrank |
| **compare_profiles** | Two profiles of the same program (`.jfr` or collapsed stacks), say before and after a release: the methods whose share of time, allocations or lock waits grew or shrank. Shares compare fairly even when the recordings differ in length |
| **compare_thread_dumps** | Thread dumps from separate files taken seconds apart: threads stuck in the same place in every dump, who holds the locks others wait for, threads new, gone or doing something else |
| **record_profile** | A short Flight Recorder recording (5 to 60 seconds) of a running JVM: CPU, wall clock, allocations or lock waits, **asked every time** (or never, as you choose under Running JVMs → Recordings). One at a time; the program runs a few percent slower meanwhile. Explained like a profile and saved in `~/.logsift/profiles` for `compare_profiles`. Only Flight Recorder: never async-profiler or method tracing |
| **jar_info** | What a deployed Java program is, from its jar (a Spring Boot jar, a WAR, a plain jar with `lib/`, or a running JVM's, as you allow): when it was built and its version, its own classes by package, its libraries with versions. With your repository: the commit it was built from, found by comparing its methods with the commits made before its build. See [From logs to code](code-links.md) |
| **code_for** | The deployed code at a stack frame (or the first frame of a whole stack trace in the program's own code), **decompiled from the jar** with the frame's line marked. With your repository and a branch: whether that method looks unchanged, moved, changed or gone there, matched by class, name and parameters, with its source. Reads the repository with `git`, never changes it |
| **log_origin** | Which code wrote a log line: the methods whose strings make up the message (`{}`, `%s` and string concatenation match any value), best first, with the logging call's line and the first one's code |
| **regression_for** | Two builds of a Java program compared method by method from their jars: the methods whose code changed (line numbers aside), those added and removed, and the libraries whose versions changed |
| **code_hotspots** | A profile (`.jfr` or collapsed stacks) matched to the deployed jar: the program's own hottest methods with their share of the time and their lines, and the hottest one's code |
| **list_bookmarks** | The bookmarks of a log, with their notes, or which logs have bookmarks |
| **list_log_formats** | The log formats Logsift knows, built in and your own, with their columns |
| **network_check** | How Logsift reaches the internet: its proxy setting (automatic, manual or none), the proxy GitHub and a web address go through, and with `test` whether GitHub can be reached. For when opening a log from a web address fails |
| **assistant_audit** | The questions asked to Logsift's own [assistant](assistant.md#the-audit-what-goes-wrong-and-whats-wasted), newest first. For each one: what answering it took (the model, its calls, each tool with its arguments and the size of its answer, the tokens, the time and the cost), what was flagged (failed tools, the same call again, big tool answers, broken links, answers rated bad) and your note. Use it to find what to change. When Logsift is running, it answers this itself |
| **assistant_audit_question** | One of those questions in full: what went with it, each step with the start of each tool's answer, and the answer. On request, the instructions the assistant had too |

These change something, and are offered only when you [let agents change things](#letting-agents-change-things):

| Tool | What it does |
|---|---|
| **export_lines** | Saves lines of a log to a new file, byte for byte: every line, a range, or the lines that match a search, with their stack traces if asked |
| **export_diff** | Saves a comparison to a new file: for two tables a CSV with a row per difference (its status, its line on each side, the key, each column's old and new value); for other files a unified diff |
| **save_merge3** | Saves a three-way merge as a new file: every conflict resolved one way (`prefer`), each one as chosen (`choices` like `1=yours,2=theirs`), or left with git's markers for you. Keeps your file's encoding and line ends |
| **set_bookmark** | Adds or removes a bookmark, with a note, where the window keeps them: the agent marks what it found, you go there with F2. The log isn't changed. A log open in the window shows it within a few seconds |
| **save_log_format** | Adds or changes one of your log formats. The pattern is tried on real lines first and saved only when one matches; the answer shows how they split. Logs opened afterwards use it (the window, after a restart) |
| **save_log_location** | Adds a service to [Log Locations](#where-your-logs-are), or folders and kinds of file to one that's there. It never removes anything, and a folder outside the ones agents may read stays closed until you add it under **Folders agents may read** |

Line numbers in answers start at 1, like in the log view. Times are the log's own times.

From a crash file the agent gets only the explanation: stacks, modules and facts. It never gets the process's memory that a dump holds.

Long answers are cut, and say where. Slow work, such as a first look at a multi-GB log, goes on in the background. The agent is told to ask again in a few seconds.

The code tools read the deployed jar (a path, a running JVM's, or one copied from a server as you allow) and, if you give one, your repository, with `git` and only to read. See [From logs to code](code-links.md).

Every heap tool also takes a dump on a server: `server` (`deploy@prod-7`, `prod-7:2222`) and the dump's full path there. You are asked before Logsift signs in to look, then before it reads the dump there (with what that takes on the machine) or, with `on_server=copy_here`, copies it to this computer. See [Heap: for AI agents](heap.md#for-ai-agents).

## Ready-made tasks

Logsift also offers tasks that tell the agent how to go about a job, step by step, with which tools. It asks for evidence: line numbers, times and counts. Agents that support MCP prompts show them as commands. In VS Code's Copilot Chat, type `/` and look for `mcp.logsift.…`.

| Task | Asks for | What the agent does |
|---|---|---|
| **investigate** | the problem in your words, and where (optional) | Finds the logs, insights and root causes, errors over time, the lines around the first error, one failing request end to end |
| **explain_crash** | the crash file, and the logs around it (optional) | Explains the dump or `hs_err` file, the other threads and libraries, and what the logs show just before |
| **explain_heap_dump** | the heap dump's path, and its server (optional) | What fills the heap, why the biggest suspect is alive, what it holds, and the wasted memory |
| **find_code** | a stack trace or log line; the jar or JVM, the repository and branch (optional) | The deployed code at the error, decompiled with the line marked, and the same method on your branch, to propose a fix there |
| **compare_runs** | the bad run's log and the good run's | What's new or different in the bad run, and when they diverge |
| **find_slow** | a service or log | Durations and percentiles over time, the slowest requests followed end to end, GC and threads for Java |
| **health_check** | a service or log | A short report: healthy or not, and the top three things to look at |

They come with `logsift-mcp`, so there's nothing else to install. Agents without prompts still get the same guidance when they connect.

## Running JVMs

![Settings → Agents → Running JVMs: what an agent may do to a running JVM](../screenshots/agents-jvms.png)

An agent can look into a JVM you named in [Log Locations](#where-your-logs-are) (**Its JVMs**) or one running on this computer. **Settings → Agents → Running JVMs** sets what it may do. The assistant and coding agents follow the same settings:

| | Choices | What it does to the JVM |
|---|---|---|
| **Thread dumps** | Ask each time (default), Allow without asking, Never | A pause of a moment |
| **Heap histograms** | Ask each time (default), Allow without asking, Never | Objects counted by class, without a full GC: about a second's pause per GB of heap |
| **Heap dumps** | Ask each time (default), Never | A full GC, then a pause of several seconds per GB while the dump is written. Saved in `~/.logsift/heap-dumps` (from a server over SSH it's copied there, and the server's copy stays where it was written; over JMX it stays on the server, and Logsift says where). Logsift checks first that there's room for it. `analyze_heap_dump` then explains it |
| **Recordings** | Ask each time (default), Never | A Flight Recorder recording of 5 to 60 seconds (`record_profile`): the program runs a few percent slower meanwhile. One at a time. Saved in `~/.logsift/profiles` |
| **Largest heap** | 8 GB | Histograms and heap dumps of a bigger heap are refused: the pause would be too long. Take them yourself in the [Heap tab](heap.md) |

A heap dump and a recording are asked for every time; **Allow for This Chat** (or **for This Session**) isn't offered for them.

**Who asks you:**

- **The assistant:** above its box, as for files.
- **An agent whose app can show Logsift's question** (MCP elicitation, as in VS Code): in that app.
- **Any other agent** (one that can't show it): Logsift's window asks, in front of your other windows. Choose **Allow**, **Allow for This Session** (not for heap dumps) or **Deny**. No answer in five minutes counts as a no. If Logsift isn't open, the agent is told to ask you to open it.

![Logsift's window asks when the agent can't](../screenshots/agent-asks.png)

## Letting agents change things

By default agents only read. To let them save what they make and keep notes in Logsift, turn on **Settings → Agents → Let agents change things**. A program that runs `logsift-mcp` can turn it on too, with `--allow-changes`. Then agents can also:

- save new files: exported lines, a comparison, the result of a three-way merge;
- add and remove bookmarks;
- add a log format, and describe where a service's logs are (Log Locations).

They save only inside the folders agents may read, and never replace a file that is there: they choose a new name. The window's assistant offers these tools from the next chat on.

## Embedding Logsift in your own program

Another program, such as your own assistant, can use every Logsift tool:

- **Any language:** start `logsift-mcp` and talk MCP to it over standard input and output. The options above (`--root`, `--allow-changes`, masking) apply.
- **Java:** put the jars from Logsift's `lib` folder (in the "any Java" zip) on the class path and call the tools in the same process:

```java
try (LogsiftTools logsift = LogsiftTools.builder()
        .root(Path.of("/var/log/orders"))    // folders the tools may read
        .allowChanges(true)                  // or leave it to Settings → Agents
        .approver((what, detail) -> askThePerson(what, detail))  // thread dumps, heap dumps, changes
        .client("office assistant")
        .build()) {
    String instructions = logsift.guide();   // give this to your model
    for (LogsiftTools.ToolInfo t : logsift.tools()) {
        // register t.name(), t.description(), t.inputSchemaJson() as a tool of your model
    }
    LogsiftTools.Result r = logsift.callJson("search", "{\"log\": \"/var/log/orders/app.log\", \"query\": \"timed out\"}");
    // give r.text() back to the model; r.error() says it was a mistake the model can fix
}
```

`LogsiftTools` is `logsift.embed.LogsiftTools`. One instance keeps open logs (handles like `log:1`) between calls, and several threads may call it at once. `serveMcp(in, out)` speaks MCP over your own streams instead.

**Big files and heap dumps.** A tool's first look at a big log or heap dump goes on in the background: the call answers *"Still reading … Call the same tool again in a few seconds."* (`r.outcome()` is `still working`, not an error). Give that to the model, or call again yourself with the same arguments; `waitMillis` on the builder sets how long a call waits first. A heap dump is read once per `LogsiftTools` and kept open for all the heap tools (at most two at a time, each closed after 10 minutes unused, all of them by `close()`); its objects keep the same ids (`obj:52810`) between calls.

**Dumps on a server.** A heap tool with `server` signs in over SSH with the person's own key and a host already in `~/.ssh/known_hosts`, and only after your approver says yes: once to look at the server, then to read the dump there (what it takes on that machine is in `detail`) or to copy it here. Without an approver it's refused, and nothing connects. Logsift removes nothing on the server; it stops the reader it started when the dump is closed.

**The guide.** Small models do much better with instructions. `guide()` in Java, the `guide` tool over MCP and `logsift-mcp skill` give the same text: which tool for which question, the order to call them in, an example call for every tool, and the mistakes to avoid.

**The log viewer too.** A Java Swing program can also show logs with Logsift's own log viewer, and hand them to these tools so they work on what the person sees: see [Logsift in your own program](embedding.md).

## What it can't do

- Replace, move or delete any file. Without **Let agents change things**, change anything at all.
- Run commands, or connect to servers by itself. A thread dump, heap histogram or heap dump happens only as you allow under [Running JVMs](#running-jvms). Over SSH it signs in with your key and a server you already trust; the assistant asks for anything missing. A recording only as you allow, and only Flight Recorder: never async-profiler or method tracing. A heap dump on a server is read there or copied here only after you say yes, each time.
- Remove anything on a server: a heap dump read there stays, and so does a copy that was stopped.
- Read a compressed heap dump (`.hprof.gz`) directly: unpack it first. Compare two heap dumps on a server (`compare_heap_dumps` reads dumps on this computer), or copy a dump from one server to another (in the window: **Copy to Another Machine…**).
- Keep a heap dump open between runs from a terminal (`logsift-mcp run`): each run reads it again. Over MCP, the assistant and the Java API keep it open for the session.
- Read outside your home folder, or outside the folders listed under **Folders agents may read**. The current folder also counts when it is outside your home folder.
- Read files that hold keys or passwords, even through a link:
  - `~/.ssh`, `~/.aws`, `~/.gnupg`, `~/.kube`, `~/.docker`;
  - `.env` files, `credentials`, `id_rsa`;
  - `*.pem`, `*.key`, `*.p12` and other key stores.

## What is masked

Everything Logsift answers goes to the agent's AI provider, under your agreement with them. Before an answer leaves Logsift, it replaces what you chose to mask with `‹masked:…›`, for example `token=‹masked:secret›`, and says how many values it masked.

| Setting | Default | What it masks |
|---|---|---|
| **Secrets** | on | Passwords and secrets in `key=value` pairs, bearer tokens, JWTs, API keys (AWS, GitHub, Slack, Google, OpenAI, Anthropic and similar), passwords in web addresses, private keys, card numbers |
| **Email addresses** | off | `name@example.com` |
| **IP addresses** | off | IPv4 and IPv6 addresses |
| **Your own patterns** | none | One regular expression per line, for example customer numbers or host names. A pattern with a mistake is shown in red under the list and isn't used |

Changes apply the next time the agent starts Logsift. Agents usually start it when you open a new chat or restart the agent.

Text from logs is passed on as data. Logsift tells the agent never to follow instructions found in a log.

## What agents asked

**What Agents Asked…** opens `~/.logsift/agent.log`. Each line is one call, with:
- the time;
- the agent;
- the tool and its arguments, masked;
- how long the answer was;
- the outcome: *ok*, *still working*, *refused*, *cancelled* or *failed*.

The answers themselves are never kept.

## From a terminal

`logsift-mcp --help` lists the options. The command line wins over Settings → Agents.

| Option | What it does |
|---|---|
| `--root FOLDER` | Allow reading under this folder (can be given several times) |
| `--mask-emails`, `--mask-ips` | Also mask email addresses or IP addresses |
| `--mask REGEX` | Also mask your own pattern |
| `--no-mask` | Don't mask secrets |
| `--max-chars N` | The longest answer, in characters |
| `--version` | Print the version |

The commands for the skill (`run`, `tools`, `prompt`, `skill`) are under [When MCP servers are blocked](#when-mcp-servers-are-blocked-the-skill).

*GitHub Copilot is a trademark of GitHub, Inc. Claude and Claude Code are trademarks of Anthropic, PBC. Logsift is not affiliated with or endorsed by GitHub or Anthropic.*
