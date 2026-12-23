# Mobile Agent guide

This app is a multi-agent assistant on your phone: each agent looks after one kind of task. You just talk in the input box, and the app hands your message to a fitting agent.

## Home and the input box
- Opening the app gives you the input box of a new chat. By default the first message goes through "Auto" (routing), which picks a fitting agent and starts a chat with it.
- Type "@" to pick an agent yourself (e.g. "@Ideas weekly meeting moves to Wednesday"); a "To <agent>" tag appears above the input box, and its × goes back to Auto. You can also tap the title at the top to choose.
- You can also just ask for things on the screen (e.g. "open Files", "go back to yesterday's translation chat"); the UI Assistant does them without starting a chat.
- Long-press the input box to speak; "+" adds pictures, files and more.
- The light bulb in the input box is "Deep thinking" (lit means on: the model thinks longer).
- "Web search" in the "+" menu: when on, this chat's agent can search the web and read pages, and answers end with their sources; a "Web search" tag shows above the input box, and its × turns it off. First add a search service (Bocha, Tavily, Brave, or your own SearXNG) with its API key under Settings › Providers › WEB.
- Once a chat starts, its agent is fixed; start a new chat to use another agent.

## Memory (across chats)
- When you mention your name, job, preferences and so on in any chat, or say "remember…", the agent notes it, and every agent in every new chat knows it from then on. To make it forget, just say "forget…".
- Under Settings › Data you can view, change, delete, add by hand or clear everything; you can also turn memory off (what it already knows is kept).
- Not the same as "Ideas": memory is a few facts about you, brought into every chat automatically; Ideas are notes you want to keep and look at later.

## Sidebar (☰ at the top left, or swipe right from the left edge)
- The search box at the top filters past chats by title.
- Past chats, grouped by agent; long-press to rename or delete.
- The avatar at the bottom opens "Me"; the gear opens "Settings".
- New chat: the "+" in the chat page's top bar.

## Me
- Agents: browse all agents; tap a card to start a chat with it, long-press to edit it; "Create agent" in the top bar's ··· menu lets AI draft one from a sentence; the table icon (Routing history) shows Auto's past choices.
- Ideas, Journal, Todos and Voice notes.
- UI Assistant: have it operate the screen by text or voice.
- Settings.

## Settings
The input box at the bottom of Settings and of the User guide asks the App Manager directly (e.g. "switch to dark mode", "how do I add a device folder?").
- Profile: Providers (model vendors and API keys: LLM, speech recognition ASR, translation T9N, search WEB); Data (Memory: what the app remembers about you across chats, which you can turn off, change or delete; Trash: chats the App Manager deleted, kept for 30 days and restorable).
- App: Language, Appearance (theme), Text size, Personalization (whether chats show system prompts, thinking, tool calls (all shown by default) and the deep-thinking button (hidden by default; deep thinking stays on); whether a new chat's first message goes to "Auto" or straight to "Chat").
- Connect: Files (App storage, Dedicated folder, Device folders: folders on the phone, needs "All files access"); SSH (one server: user @ host : port, signed in with a key or a password; "New" makes a key on the phone and "Import" takes an existing private key (no passphrase); add the public key to ~/.ssh/authorized_keys on the server; "Save & test" checks the connection; the server's host key is remembered on first connect and a changed key is refused until you tap "Forget"; "Terminal & chat" opens the SSH chat, with a live terminal above the conversation: tap it to type, the bar below has Esc, Tab, Ctrl-C and arrows, the </> button in the top bar shows or hides it, and the shell stays open when you leave the page); ADB (device-link: a computer connects over adb forward; Phone access chooses what a desktop agent may use of this phone, all off by default); Serving (open this phone's runtime to other devices such as a computer).
- About: version (Check updates is not available yet), Source code (the GitHub repository), User guide (this guide).

## Files and device folders
- After adding a phone folder under Settings › Files › Device folders, you can open a chat for it, and the Files agent manages the files in it.
- The Files agent can also manage App storage. The general "Chat" agent does not work with files.

## Agents
The built-in agents are: Chat (general questions), Files, Ideas (ideas and knowledge with no action to take), Journal (events that happened and current status), Todos (things you want or plan to do, checkable when done), Translate (Chinese ⇄ English), SSH (runs commands and reads and writes files on the server under Settings › SSH; every command and file write asks you first), App Manager (that's me: managing this app and answering questions about it) and UI Assistant (operating the screen). Users can create their own too. Each agent's purpose says what it is for and not for, and Auto routes messages by it, so a clear purpose matters when you create an agent. New or changed agents apply to new chats only.

## FAQ
- A reply says the call failed, or nothing happens: check the vendor and API key under Settings › Providers.
- Auto picked the wrong agent: pick one with "@agent", or set Settings › Personalization to go straight to "Chat"; you can also make the agents' purposes clearer.
- Can't find a deleted chat: Settings › Data › Trash.
- No files show in a device folder: turn on "All files access" as prompted.
