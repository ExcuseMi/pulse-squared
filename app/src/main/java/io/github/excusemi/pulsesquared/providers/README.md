# providers

The provider framework.

- `core/`: the types (`Providers.kt`, with `ConditionSpec`), `ProviderRegistry`, `PhoneReminders` (the one app channel), `FactStore` (provider facts: value, time, validity; stale is unknown) and `LiveFacts` (log line and CONDITION_CHANGED per change, expiry timer, Remote help `facts`; `FactUse`: which facts the rules use). `Triggers` (`LiveTriggers`: a provider trigger fired, its log line, TRIGGER_FIRED, Remote help). `Content` (SlotKind, ContentSlot, FamilySlots, ContentStore, ContentOwners, ContentWriter): one owner per watch slot.
- `ui/`: `FieldRows`, `RoutineList` (the While routines of the Routines tab), `SetupRoute` (the ntfy and email setup pages), `ContentScreen` (On the watch and a slot's page).
- `builtin/automations/`: provider `app:automations` (the app's actions), `AutomationSetting` (a watch setting through the guards).
- `builtin/calendar/`: `CalendarData` (the calendars' data side), `CalendarRuntime`, `ReminderText`, and `CalendarFacts`: the fact "In an event of <calendar>" (`app:calendar/in_event:<id>`).
- `builtin/ntfy/`, `builtin/health/`, `builtin/email/`: ntfy (`app:ntfy`), health signals (`app:health`) and Email (`app:email`, IMAP read-only, the fact "Unread mail from important senders"); their messages are routine triggers. See builtin/README.md.
- `builtin/content/`: the built-in content providers (`app:autoface`, `app:tide`, `app:worldtime`, `app:wakeup`), `LiveContent` (the one writer, the plugins' gate, the slots of a watch, Remote help `content`) and `TideFacts` (high or low tide within 1 h, in the tide area).
- `plugin/`: the adapters that turn Kotlin and JS plugins into providers (`PluginProviders`), `PluginFacts` and `DeclaredConditions` (plugin facts), `PluginCalendars` (the plugins' calendars, role DATA, added to `CalendarData`), `PluginTriggers` and `DeclaredTriggers` (plugin triggers). `LivePluginProviders` wires them to the hub. A plugin's notification is a routine trigger (`routine/live/MessageTriggers`).

Rule: built-ins are native providers on the same interface as plugins (`ProviderSupplier`, `Provider`), with no special path. The UI never shows them as plugins: no plugin wording, no plugin page, no permission prompt; they show by name ("Phone", "Calendars").
