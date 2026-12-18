# Mobile Agent guide

This app is a multi-agent assistant on your phone: each agent looks after one kind of task. You just talk in the input box, and the app hands your message to a fitting agent.

## Home and the input box
- Opening the app gives you the input box of a new chat. By default the first message goes through "Auto" (routing), which picks a fitting agent and starts a chat with it.
- Type "@" to pick an agent yourself (e.g. "@Ideas weekly meeting moves to Wednesday"); a "To <agent>" tag appears above the input box, and its × goes back to Auto. You can also tap the title at the top to choose.
- You can also just ask for things on the screen (e.g. "open Cloud", "go back to yesterday's translation chat"); the UI Assistant does them without starting a chat.
- Long-press the input box to speak; "+" adds pictures, files and more.
- The light bulb in the input box is "Deep thinking" (lit means on: the model thinks longer).
- "Web search" in the "+" menu: when on, this chat's agent can search the web and read pages, and answers end with their sources; a "Web search" tag shows above the input box, and its × turns it off. First add a search service (Bocha, Tavily, Brave, or your own SearXNG) with its API key under Settings › Providers › WEB.
- Once a chat starts, its agent is fixed; start a new chat to use another agent.

## Memory (across chats)
- When you mention your name, job, preferences and so on in any chat, or say "remember…", the agent notes it, and every agent in every new chat knows it from then on. To make it forget, just say "forget…".
- Under Settings › Memory you can view, change, delete, add by hand or clear everything; you can also turn memory off (what it already knows is kept).
- Not the same as "Ideas": memory is a few facts about you, brought into every chat automatically; Ideas are notes you want to keep and look at later.

## Sidebar (☰ at the top left, or swipe right from the left edge)
- New chat: back to a fresh input box.
- Agents: browse all agents; tap a card to start a chat with it, long-press to edit it; "Create agent" lets AI draft one from a sentence; "Routing history" shows Auto's past choices.
- Create: entries such as Ideas, Journal and Voice notes (some not open yet).
- Cloud: App storage, Dedicated folder, Device folders (folders on the phone; needs "All files access"), SSH, ADB.
- Shortcuts to Ideas, Journal and Voice notes.
- Past chats, grouped by agent; long-press to rename or delete.
- The avatar at the bottom opens "Me"; the gear opens "Settings".

## Me
My agents, Ideas, Journal, My voice (voice notes), the UI Assistant (have it operate the screen by text or voice), and more.

## Settings
- Avatar, Voice, Language, Text size, Appearance (theme).
- Providers: model vendors and API keys (LLM, speech recognition ASR, translation T9N, search WEB).
- Serving: open this phone's runtime to other devices such as a computer.
- Trash: deleted chats are kept for 30 days and can be restored.
- Memory: what the app remembers about you across chats; turn it on or off, change or delete items.
- New chat: whether the first message goes to "Auto" or straight to "Chat".
- UI Assistant: show the floating button (hidden by default), what tapping it does, which side it sits on.
- Roadmap.

## Files and device folders
- After adding a phone folder under Cloud › Device folders, you can open a chat for it, and the Files agent manages the files in it.
- The Files agent can also manage App storage. The general "Chat" agent does not work with files.

## Agents
The built-in agents are: Chat (general questions), Files, Ideas, Journal, App Manager (that's me: managing this app and answering questions about it) and UI Assistant (operating the screen). Users can create their own too. Each agent's purpose says what it is for and not for, and Auto routes messages by it, so a clear purpose matters when you create an agent. New or changed agents apply to new chats only.

## FAQ
- A reply says the call failed, or nothing happens: check the vendor and API key under Settings › Providers.
- Auto picked the wrong agent: pick one with "@agent", or set Settings › New chat to go straight to "Chat"; you can also make the agents' purposes clearer.
- Can't find a deleted chat: Settings › Trash.
- No files show in a device folder: turn on "All files access" as prompted.
