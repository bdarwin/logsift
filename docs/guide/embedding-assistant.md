---
layout: guide
title: The assistant in your program
description: Putting Logsift's assistant, the chat that answers with Logsift's tools, in a Java Swing program of your own, beside Logsift's log viewer.
---

# The assistant in your program

Logsift's [assistant](assistant.md) is a Swing component too: `logsift.ui.AssistantView`. Put it beside the [log viewer](embedding.md) in your own program, and the person asks about the logs on screen. GitHub Copilot or Claude Code answers with Logsift's tools, and every line it cites is a click away in your viewer. The chats, their history and search, the models and their costs, and the audit come with it. Logsift's own window uses the same component.

Read [Logsift in your own program](embedding.md) first: it says how to get the jars, and the assistant follows the same rules as the viewer.

![Logsift's assistant beside Logsift's log viewer in a plain window of another program](../screenshots/embedded-assistant.png)

## Quick start

With the jars on the class path (all of `lib`: the assistant needs `copilot-sdk*`, `jackson-*`, `commonmark*` and `jna` too), a complete program:

```java
import java.awt.BorderLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.file.Path;
import javax.swing.*;
import logsift.embed.LogsiftTools;
import logsift.theme.LogsiftTheme;
import logsift.ui.AssistantView;
import logsift.ui.AssistantViewActions;
import logsift.ui.AssistantViewHost;
import logsift.ui.LogViewer;
import logsift.ui.LogsiftContext;

public class AssistantQuickStart {
    public static void main(String[] args) {
        Path log = Path.of(args[0]);
        Path home = Path.of(System.getProperty("user.home"), ".myapp", "logsift");

        // 1. Once per program: one context and one tools instance, for the viewers and the assistant
        LogsiftContext logsift = LogsiftContext.of(home);
        LogsiftTools tools = LogsiftTools.builder()
                .home(home)
                .root(log.toAbsolutePath().getParent())        // folders the tools may read
                .client("my app")
                .build();

        SwingUtilities.invokeLater(() -> {
            LogsiftTheme.install(false);                       // optional: Logsift's look

            // 2. A viewer, shared with the tools: the assistant reads the log as it is on screen
            LogViewer viewer;
            try {
                viewer = LogViewer.opener(logsift).open(log);
            } catch (java.io.IOException e) {
                JOptionPane.showMessageDialog(null, "Can't open " + log + ": " + e.getMessage());
                return;
            }
            viewer.shareWith(tools);

            // 3. The assistant, with the same context and tools
            AssistantView assistant = AssistantView.builder(logsift)
                    .tools(tools)
                    .host(new AssistantViewHost() {
                        @Override
                        public LogViewer shownViewer() {
                            return viewer;                     // the log the person is looking at
                        }
                    })
                    .approver((what, detail) -> askThePerson(what, detail))
                    .build();

            // its commands in your menus
            AssistantViewActions a = assistant.actions();
            JMenu menu = new JMenu("Assistant");
            menu.add(a.focusInput());
            menu.add(a.newChat());
            menu.add(a.stop());
            menu.add(a.settings());
            JMenuBar bar = new JMenuBar();
            bar.add(menu);

            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, viewer, assistant);
            split.setResizeWeight(1);                          // the log gets what's left
            JFrame frame = new JFrame("My app");
            frame.setJMenuBar(bar);
            frame.add(split, BorderLayout.CENTER);
            frame.setSize(1300, 760);
            frame.setDefaultCloseOperation(WindowConstants.DISPOSE_ON_CLOSE);
            frame.addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosed(WindowEvent e) {
                    assistant.close();                         // 4. Close what you open
                    viewer.close();
                    tools.close();
                }
            });
            frame.setVisible(true);
            split.setDividerLocation(0.62);
        });
    }

    static boolean askThePerson(String what, String detail) {
        return JOptionPane.showConfirmDialog(null, detail, "Allow: " + what + "?",
                JOptionPane.YES_NO_OPTION) == JOptionPane.YES_OPTION;
    }
}
```

Run it as the viewer's [quick start](embedding.md#quick-start), with Java 21 or newer:

```
java --enable-native-access=ALL-UNNAMED -cp "out:libs/logsift/*" AssistantQuickStart /var/log/orders/app.log
```

The assistant connects the first time it is shown. With GitHub Copilot (the default), a person who isn't signed in gets **Sign In to GitHub…** in the chat; with Claude Code, they sign in once in a terminal with `claude auth login`. Then they ask. `./gradlew embedDemo` in Logsift's source shows the assistant beside the viewer, with **Ask the Assistant About This Line** wired to it.

## The rules

1. **Swing thread.** Make, use and close the assistant on the Swing thread (`SwingUtilities.invokeLater`).
2. **One context and one tools instance per program**, for the viewers and the assistant alike. The assistant reads the logs you share with those tools (`viewer.shareWith(tools)`), with the line numbers on screen. Two assistants of one context share their chats and connection; two contexts must not have the same folder (the second one's chats wouldn't be kept).
3. **Close what you open.** `assistant.close()` when it goes away for good: it stops the answer under way, and with the last assistant of its context, lets the assistant's program go and closes its chats. Hiding it (taking it out of your window) is not closing it: it keeps the chat for when it's shown again.
4. **Ask the person.** Give the builder an `approver` to ask before the assistant touches a running program (a thread dump, a heap dump) or changes something; without one, it asks in the chat, above the question box, as in Logsift. Files and folders you didn't share or name are asked about in the chat, as its settings say. Whether it may change things at all (save files, set bookmarks) is the tools': `allowChanges` on `LogsiftTools.builder()`.
5. **Choose who answers.** By default the person chooses in its settings: GitHub Copilot, through the Copilot runtime that comes with Logsift (nothing to install), or Claude Code, their own `claude` program. `.engines(AssistantView.Engine.COPILOT)` allows only Copilot (or `CLAUDE` only Claude Code); its settings then don't offer the other.
6. **Sign-in is the person's own.** Copilot is signed in as it is for Copilot's own program (its folder `~/.copilot`, or the system's credential store), so a person signed in there is signed in here too. `.copilotHome(folder)` keeps your program's Copilot sign-in apart: the person signs in once, from the chat. Claude Code is always signed in as the `claude` program is. Logsift keeps no sign-in of its own.
7. **Cost.** Your program pays nothing; the person's subscription pays for what the model reads and writes, as in Logsift. Embedding adds no model calls: it connects when first shown and asks the model only when the person asks (or your program calls `ask`). Pictures cost tokens only when the person pastes or drops them (or your program adds one with `addImage`); nothing takes screenshots by itself. The tools are offered the way Logsift offers them (the common ones first, the rest found when needed), each tool's answer is kept to 8,000 characters, and the welcome, the suggestions, the costs and the audit are worked out here, without the model.
8. **Use only the public types:** `AssistantView`, `AssistantViewActions` and `AssistantViewHost`, with those of the [viewer](embedding.md#the-rules).

## What it keeps

Everything goes to its context's folder (`~/.myapp/logsift` above), nothing to Logsift's own:

| What | Where |
|---|---|
| The chats, their costs and the audit | `chat/chats.duckdb` |
| Pictures pasted into questions | `chat/images/<chat>/`, removed with their chat |
| Who answers, the model, the programs chosen | `chat/settings.properties` |
| What it's told, its text size, whether to ask before other files | `chat/assistant.properties`, `chat/instructions.md` |
| What the audit keeps and flags | `chat/audit.properties` |
| Its panels (the chats at the left, the box's height) | the context's preferences: `settings.properties`, or the node you gave `LogsiftContext.builder().preferences(…)` |

The working folders of the assistants' programs are in `chat/` too. `LogsiftContext.standard()` is Logsift's own: an assistant with it shares chats and settings with the Logsift app (`~/.logsift`).

## Using it

| Method | What it does |
|---|---|
| `ask(question)` | Asks now, as if typed and sent, with the log shown and the lines chosen. When it can't answer yet (not connected, not signed in, answering), the question waits in the box; it gives `false` then |
| `prefill(question)`, `focusInput()` | A question in the box for the person to finish; the focus in the box |
| `addImage(image, name)` | A picture for the next question, as if the person pasted it (a screenshot of your program, say): shown above the box with **×**, made smaller when big, and sent only when the person asks. Safe from any thread |
| `newChat()`, `stop()` | A new chat (the one shown is kept); stops the answer under way |
| `isReady()`, `isAnswering()`, `engineName()` | Connected and signed in; answering now; "GitHub Copilot" or "Claude Code" |
| `context()` | Where it keeps its chats and settings |
| `close()`, `isClosed()` | See the rules |

**Pictures** work as in Logsift: the person pastes a screenshot (Ctrl+V, ⌘V on macOS) or drops picture files on the question box, and they go with the question to a model that sees pictures. See [Pictures in a question](assistant.md#pictures-in-a-question).

`addListener` hears `answering(view, true/false)`, `readyChanged` and `closed`.

To connect the viewer's **Ask the Assistant About This Line** to it, have the viewer's host give the question to the assistant:

```java
LogViewerHost viewerHost = new LogViewerHost() {
    @Override
    public void askAssistant(LogViewer viewer, String question) {
        assistant.prefill(question);   // or assistant.ask(question) to send it at once
    }
};
```

## Actions

`assistant.actions()` gives its commands as Swing `Action`s, with a name, a tooltip and an icon: **Ask**, **Stop**, **New Chat**, **Chats**, **Ask the Assistant…** (the focus in the box), **Assistant Settings…**, **Assistant Audit**, **Bigger Text** and **Smaller Text**. Only the last two have keys (⌘= and ⌘-, Ctrl+= and Ctrl+-), which work while the focus is in the assistant; give the others yours with `putValue(Action.ACCELERATOR_KEY, …)` (Logsift's window uses ⌘I / Ctrl+I to show it). An action that can't do anything now is disabled: **Ask** with an empty box or while answering, **Stop** when it isn't, **New Chat** while it is, and all of them once it's closed.

## What it asks of your program

Give the builder an `AssistantViewHost` and override what your program does. A feature whose method you don't override isn't offered (its button isn't shown), unless the table says what happens without it.

| Method | What it does |
|---|---|
| `shownViewer()` | The viewer the person is looking at: the assistant is told it's the one shown, with the lines chosen in it, and suggests questions about it. Without it, the assistant is told which logs are open |
| `showViewer(viewer)` | Brings that viewer into view (its tab, its window) after a line link, **Find in the log** or **Open in Query** worked in it. Without it, the viewer still goes there, wherever it is |
| `openLine(viewer, from, to)` | A line link in an answer: the viewer has selected the lines already. By default it calls `showViewer` |
| `openFile(file, line)` | Links to files not in your viewers (a log the assistant opened itself), and **Open Heap Dump** |
| `showSettings(view)` | The settings button opens yours. Without it, it opens Logsift's assistant settings: who answers, what it's told, what it reads, the audit |
| `hide(view)` | The × in its header |
| `placement()`, `move(view, to)` | Where it is (`TAB`, `SIDE`, `WINDOW`; `TAB` by default) and the move button. In a tab or window of its own, 720 pixels or wider, it shows the chats at its left |
| `showAssistant(view)` | Brings it into view: the audit opens a question in its chat |
| `answered(view, chat)` | An answer is done: for a notification or a badge while it's out of view |

GC charts and Log Locations are Logsift's window's: in your program, the assistant still draws the heap chart under `analyze_gc` in the chat, and reads the services' log locations your tools were given (`logLocations` on `LogsiftTools.builder()`).

## Look and feel

Like the viewer, it paints with your program's look and feel and never sets one. Violet means AI: its sparkles, headings, links to lines and the ask box take the `Logsift.ai` keys of [Logsift's look](theme.md), and under a look without them, Logsift's Classic violet. Tested under Logsift's look, light and dark, and under Swing's own Metal.

## Troubleshooting

| What you see | Why, and what to do |
|---|---|
| `IllegalStateException: An assistant needs its tools` | Give the builder your `LogsiftTools`: `.tools(tools)` |
| `IllegalStateException` about the Swing thread | Build it in `SwingUtilities.invokeLater` |
| `NoClassDefFoundError` naming `com.microsoft.copilot`, `com.fasterxml.jackson` or `org.commonmark` | The assistant's jars are missing: put all of `lib` on the class path |
| "Connecting…" and nothing else | It connects when first shown: it has to be in a visible window |
| "Not signed in to GitHub Copilot" | **Sign In to GitHub…** in the chat. With `copilotHome`, the person signs in once for your program |
| "Claude Code isn't installed" | Install it and sign in once in a terminal (`claude auth login`), or allow only Copilot: `.engines(AssistantView.Engine.COPILOT)` |
| It doesn't know the log on screen | Share it with the same tools (`viewer.shareWith(tools)`), and return it from `shownViewer()` |
| A line link does nothing | The log's viewer was closed, or it isn't shared with the assistant's tools |
| "Another Logsift has the chats open, so this one's chats won't be kept" | Two contexts (or programs) use the same folder: give each its own |
| It asks in the chat instead of your dialog | Give the builder your `approver` |
| Chats or settings show up in Logsift itself | The assistant uses `LogsiftContext.standard()`: use `LogsiftContext.of(yourFolder)` |
| The program doesn't end after its window closes | An assistant, a viewer or `LogsiftTools` wasn't closed |
