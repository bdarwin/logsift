---
layout: guide
title: From logs to code
description: How agents go from a stack trace or log line to the deployed Java code that wrote it, decompiled from the jar, and to the same method on a branch of your repository.
---

# From logs to code

A stack trace says *where* something failed: `at com.acme.orders.OrderService.total(OrderService.java:118)`. To say *why*, an agent needs the code at line 118, and it has to be the code that ran, not whatever is on your branch today. Logsift gives agents tools for that (for coding agents, the assistant and your own program alike):

| Tool | Give it | It answers |
|---|---|---|
| **jar_info** | the deployed jar (or a running JVM) | What the jar is: a Spring Boot jar, a WAR or a plain jar with `lib/`; when it was built and its version; its own classes by package; its libraries with versions |
| **code_for** | a stack frame or a whole stack trace (or a class, method and line); optionally your repository and a branch | The method that ran, **decompiled from the jar**, with the frame's line marked; with a repository, whether that method looks unchanged, moved, changed or gone on the branch, and its source there |
| **log_origin** | a log line | Which methods wrote it: those whose strings make up the message (`{}`, `%s` and string concatenation match any value), best first, with the logging call's line and the first one's code |
| **regression_for** | two builds' jars (`before`, `after`) | The methods whose code changed between them, those added and removed, by class, and the libraries whose versions changed: where to look first when a new release misbehaves |
| **code_hotspots** | a profile (`.jfr` or collapsed stacks) and the jar | The program's own methods the profile spends the most in, with their share of the time and their lines, and the hottest one's code |

They only read. Logsift never changes your repository, and never changes or removes anything on a server.

## The jar is the version

Services in many offices carry no commit hash, and sources jars aren't kept for every component. Logsift doesn't need either: the deployed jar *is* the version that wrote the log. Its classes keep the line numbers the stack trace refers to, the strings the log lines are made of, and the methods they call. Logsift reads them straight from the jar:

- a **Spring Boot jar**: its classes in `BOOT-INF/classes`, its libraries as jars inside it in `BOOT-INF/lib`, read in memory, never unpacked to disk;
- a **WAR**: `WEB-INF/classes` and `WEB-INF/lib`;
- a **plain jar** with its libraries beside it, in `lib/` or named by its manifest's `Class-Path`;
- a **folder** of jars (the jars at the top are the program, `lib/` its libraries), an unpacked Spring Boot jar or WAR, or a folder of compiled classes.

Library versions come from inside each library (its `pom.properties` or manifest), not only from its file name. Build time and version come from Spring Boot's `build-info.properties`, the manifest, or a `git.properties` when your build adds one.

The program's own classes are indexed the first time (a few seconds for a big jar) and the index is kept in Logsift's folder (`cache/code`), by the jar's size, time and contents: the same jar is never read twice, and a new build is read again. Libraries aren't indexed; Logsift only looks inside one when a frame is in it.

## Which jar

Tell the agent where the jar is, or let it find it:

- **A path**: `jar=/opt/orders/orders.jar` (also a WAR or a folder). It must be inside the folders agents may read (**Settings → Agents**), like any file.
- **A service's name** from [Log Locations](agents.md#where-your-logs-are): `jar=orders` looks for the one jar or WAR in the service's log folders or just above them (`/opt/orders/logs` → `/opt/orders/orders.jar`).
- **A running JVM**: `jvm=jvm:1` (from `list_jvms`), a service or a program. Logsift asks the JVM for its class path, **after you say yes**: nothing is paused or changed. A JVM on this computer: its jars are read where they are. A JVM on a server over SSH: its jar is copied, see below. Over JMX the jars can't be copied; the answer says where they are.
- **A jar on a server**: `jar=/opt/orders/orders.jar server=deploy@prod-7`. You are asked before Logsift signs in to look at the jar's size, then before it copies it to Logsift's folder on this computer (`cache/code-jars`). The jar stays on the server; the copy here is used again while the jar's size is the same.

## Branches

The deployed jar and your branches drift apart: a fix merged since, a method moved, one removed. Line numbers alone can't follow that, so Logsift matches by **method**: the class, the method's name and its parameter types. Give `code_for` your repository (`repo=~/src/orders`, a folder agents may read) and a branch, tag or commit (`branch=release/2.3`; without it, the branch checked out). Logsift reads the file as it is on that branch with `git show`, without checking anything out, and says:

| Answer | Means |
|---|---|
| **looks unchanged** | The method is on the same lines, with the same strings and the same calls. The marked line is the deployed line |
| **moved** | The same strings and calls, the whole method some lines higher or lower: the marked line is where the deployed line is now |
| **changed** | Strings or calls differ (named in the answer: *the branch's method calls validate(), the deployed one doesn't*), or its statements were added, removed or rearranged. Nothing is marked: the deployed line may be other code there |
| **gone** | The class on the branch has no such method (other methods of that name are listed) |
| **not on the branch** | No source file for the class on the branch: moved, renamed or removed |

### Which commit was it built from?

`jar_info` with `repo` (and a `branch`) looks for the commit the jar was built from, when the jar doesn't name one: it takes the commits made in the 30 days up to the jar's build time (from `build-info.properties`, the manifest, or the newest class in the jar; without one, the latest 60 commits) and compares the deployed methods with the source at each. Only the files that changed among those commits tell them apart, so only those are read. It answers with the commit where all methods fit, or several in a row when only other files changed between them; otherwise *no exact match* with the closest, or *no match*: built from changes that weren't committed, from another branch, or from older code.

*Looks unchanged* compares what both say about the method, not every byte: a change that keeps the same lines, strings and calls (a `<` that became `<=`) can't be seen this way. The branch's source is shown with it, so the agent can read it.

## Decompiled code

The method comes from the jar, turned back into Java by [Vineflower](https://github.com/Vineflower/vineflower), the open-source decompiler, in memory. It reads like the source but isn't it:

- local variable names are the source's only when the jar was compiled with them (Gradle and Maven do by default); otherwise they read `var1`, `var2`;
- loops, `else` branches, string concatenation and lambdas may be written differently, and varargs show as arrays;
- comments and blank lines are gone.

That's why every line of decompiled code is shown with the **source line it came from** (the left column), and the frame's line is marked with `>>`:

```
   14 |     if (sum > 100) {
>> 15 |         LOG.warn("Order for " + customer + " too big: " + sum, new Object[0]);
   16 |         throw new IllegalStateException("order too big for " + customer);
```

A long method shows its first line and the lines around the mark (`lines=` for more). When the frame's line isn't a line of that method in the jar, the answer says so: the log came from another build than the jar you gave.

Fix suggestions belong on the branch's source, not on the decompiled text: ask the agent to use `code_for` with `repo` and `branch` before it proposes a change.

## Between two builds

`regression_for before=orders-1.4.1.jar after=orders-1.4.2.jar` compares the program's own classes method by method, by their bytecode with line numbers set aside: a method that only moved because code above it changed isn't listed. A lambda counts as part of the method it is written in. It lists the changed methods with their lines in each build, the added and removed ones, and the libraries that were added, removed or changed version. `filter=com.acme.orders` keeps only some classes.

## Hot code from a profile

`code_hotspots` reads a profile (a Flight Recorder recording or collapsed stacks, as [Profiling](profiling.md) does) and keeps only the program's own methods found in the jar: each with its share of the time, of its own and with what it calls, and its lines, then the hottest one's code. Profiles name methods without line numbers, so nothing is marked. `analyze_profile` explains the whole profile, libraries and the JDK included.

## What gets masked

Code goes through the same [masking](agents.md#what-is-masked) as every answer: a password or key written in the code shows as `‹masked:…›`.

## Limits

- Java only, for now. Native code (C++ frames, through a symbol store) is planned.
- A class compiled without line numbers can't have its lines marked; `jar_info` says when.
- `log_origin` finds messages built from the program's own strings. A message made only of values, or written by a library, isn't found; a library's own messages are not searched.
- A shaded jar (libraries' classes copied in with the program's) counts them all as the program's own.
- Over SSH, only the program's own jar is copied; libraries beside a plain jar stay on the server.

## Example

You paste a stack trace into Copilot Chat and ask why it fails:

1. The agent calls `jar_info jar=/opt/orders/orders.jar`: a Spring Boot jar built on 30 November, version 1.4.2, Spring Boot 3.3.4.
2. `code_for` with the stack trace: `OrderService.total`, decompiled, line 16 marked: `throw new IllegalStateException("order too big for " + customer)`.
3. `code_for` again with `repo=~/src/orders branch=main`: *looks unchanged*, with the source, line 16 marked. On `branch=next`: *changed: the branch's method calls validate(), the deployed one doesn't*.
4. It explains the failure from that code and proposes the fix on `main`.

The ready-made task **find_code** (in VS Code, `/mcp.logsift.find_code`) walks an agent through these steps.
