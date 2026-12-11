package com.timetokill;

import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;

@ConfigGroup("timetokill")
public interface TimeToKillConfig extends Config
{
    @ConfigItem(keyName = "showOverlay", name = "Show overlay", description = "Show overlay", position = 0)
    default boolean showOverlay() { return true; }

    @ConfigItem(keyName = "announcePersonalBest", name = "Announce personal bests", description = "Announce personal bests", position = 1)
    default boolean announcePersonalBest() { return true; }

    @ConfigItem(keyName = "showNpcName", name = "Show NPC name", description = "Show NPC name", position = 2)
    default boolean showNpcName() { return true; }

    @ConfigItem(keyName = "showCurrent", name = "Show current kill time", description = "Show current kill time", position = 3)
    default boolean showCurrent() { return true; }

    @ConfigItem(keyName = "showPersonalBest", name = "Show personal best", description = "Show personal best", position = 4)
    default boolean showPersonalBest() { return true; }

    @ConfigItem(keyName = "showAverage", name = "Show average kill time", description = "Show average kill time", position = 5)
    default boolean showAverage() { return false; }

    @ConfigItem(keyName = "showRecent", name = "Show most recent kill", description = "Show most recent kill", position = 6)
    default boolean showRecent() { return false; }

    @ConfigItem(keyName = "showHourly", name = "Show kills per hour", description = "Show kills per hour", position = 7)
    default boolean showHourly() { return false; }

    @ConfigItem(keyName = "showCount", name = "Show total kills", description = "Show total kills", position = 8)
    default boolean showCount() { return false; }

    @ConfigItem(keyName = "keepVisible", name = "Keep visible outside combat", description = "Keep visible outside combat", position = 9)
    default boolean keepVisible() { return false; }

}
