# Time To Kill

A RuneLite plugin that automatically tracks NPC kill times, personal bests, and combat statistics in Old School RuneScape.

## Features

- Automatic kill timing starting from your first detected attack.
- Game-tick-based timing.
- Real-time combat timer.
- Top three fastest kills for each NPC.
- Most recent and average kill times.
- Estimated kills per hour.
- Total recorded kills.
- Searchable NPC dropdown.
- Personal best chat notifications.
- Customizable on-screen overlay.
- Final kill time displayed for six seconds after combat.
- Persistent statistics saved separately for each RuneScape account.
- Individual NPC statistics reset.
- Protection against artificially fast records from previously damaged NPCs.

## Chat Commands

Use the `!ttk` command to display your personal best for a specific NPC.

Examples:

- `!ttk cow`
- `!ttk hill giant`
- `!ttk abyssal demon`

NPC names are case-insensitive. Command responses are displayed locally in your game chat.

## Overlay Settings

Customize which statistics appear on your screen through the RuneLite plugin configuration menu.

Available options include:

- NPC name
- Current kill time
- Personal best
- Average kill time
- Most recent kill
- Estimated kills per hour
- Total recorded kills
- Visibility outside combat

## How It Works

Kill times are calculated using game ticks, with each tick representing approximately 0.6 seconds.

The plugin attempts