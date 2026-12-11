
package com.timetokill;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class KillStatistics
{
    private int killCount;
    private long totalTicks;
    private int mostRecentKill;

    private final List<Integer> fastestKills =
            new ArrayList<>();

    public boolean recordKill(int ticks)
    {
        if (ticks <= 0)
        {
            return false;
        }

        boolean personalBest =
                fastestKills.isEmpty()
                        || ticks < fastestKills.get(0);

        killCount++;
        totalTicks += ticks;
        mostRecentKill = ticks;

        fastestKills.add(ticks);
        Collections.sort(fastestKills);

        if (fastestKills.size() > 3)
        {
            fastestKills.remove(3);
        }

        return personalBest;
    }

    public int getKillCount()
    {
        return killCount;
    }

    public int getMostRecentKill()
    {
        return mostRecentKill;
    }

    public int getPersonalBest()
    {
        return fastestKills.isEmpty()
                ? 0
                : fastestKills.get(0);
    }

    public List<Integer> getFastestKills()
    {
        return new ArrayList<>(fastestKills);
    }

    public double getAverageTicks()
    {
        return killCount == 0
                ? 0
                : (double) totalTicks / killCount;
    }

    public double getKillsPerHour()
    {
        double averageSeconds = getAverageTicks() * 0.6;

        return averageSeconds <= 0
                ? 0
                : 3600.0 / averageSeconds;
    }

    public String serialize()
    {
        StringBuilder data = new StringBuilder();

        data.append(killCount)
                .append(",")
                .append(totalTicks)
                .append(",")
                .append(mostRecentKill);

        for (int ticks : fastestKills)
        {
            data.append(",").append(ticks);
        }

        return data.toString();
    }

    public static KillStatistics deserialize(String data)
    {
        if (data == null || data.isEmpty())
        {
            return null;
        }

        try
        {
            String[] parts = data.split(",");

            if (parts.length < 4 || parts.length > 6)
            {
                return null;
            }

            KillStatistics stats = new KillStatistics();

            stats.killCount = Integer.parseInt(parts[0]);
            stats.totalTicks = Long.parseLong(parts[1]);
            stats.mostRecentKill = Integer.parseInt(parts[2]);

            if (stats.killCount <= 0
                    || stats.totalTicks < stats.killCount
                    || stats.mostRecentKill <= 0
                    || stats.mostRecentKill > stats.totalTicks
                    || parts.length - 3 != Math.min(3, stats.killCount))
            {
                return null;
            }

            for (int i = 3; i < parts.length; i++)
            {
                int ticks = Integer.parseInt(parts[i]);

                if (ticks <= 0 || ticks > stats.totalTicks)
                {
                    return null;
                }

                stats.fastestKills.add(ticks);
            }

            Collections.sort(stats.fastestKills);

            return stats;
        }
        catch (NumberFormatException e)
        {
            return null;
        }
    }

    public static String formatTime(double ticks)
    {
        long tenths = Math.round(ticks * 6);

        long minutes = tenths / 600;
        long seconds = (tenths / 10) % 60;
        long decimal = tenths % 10;

        return String.format(
                Locale.ROOT,
                "%02d:%02d.%d",
                minutes,
                seconds,
                decimal
        );
    }
}
