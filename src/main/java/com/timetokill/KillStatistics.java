package com.timetokill;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

public class KillStatistics
{
    // Unique snapshot revisions, even when switching profiles or resetting stats.
    private static final AtomicLong NEXT_VERSION = new AtomicLong();

    private int legacyCount;
    private int legacyRecent;
    private long legacyTicks;
    private final List<Integer> legacyBest = new ArrayList<>();
    private final List<Integer> history = new ArrayList<>();
    private long version = NEXT_VERSION.incrementAndGet();

    public boolean recordKill(int ticks)
    {
        if (ticks <= 0)
        {
            return false;
        }

        int best = getPersonalBest();
        history.add(ticks);
        version = NEXT_VERSION.incrementAndGet();
        return best == 0 || ticks < best;
    }

    public int getLegacyCount()
    {
        return legacyCount;
    }

    public long getVersion()
    {
        return version;
    }

    public List<Integer> getHistory()
    {
        return new ArrayList<>(history);
    }

    public boolean deleteKill(int index, long expectedVersion)
    {
        if (version != expectedVersion || index < 0 || index >= history.size())
        {
            return false;
        }

        history.remove(index);
        version = NEXT_VERSION.incrementAndGet();
        return true;
    }

    // Rank is zero-based, as displayed in the Top 3 list.
    public boolean deleteFastestKill(int rank, long expectedVersion)
    {
        if (version != expectedVersion)
        {
            return false;
        }

        List<RankedKill> ranked = getRankedKills();
        if (rank < 0 || rank >= ranked.size())
        {
            return false;
        }

        RankedKill kill = ranked.get(rank);
        if (!kill.legacy)
        {
            return deleteKill(kill.index, expectedVersion);
        }

        legacyBest.remove(kill.index);
        legacyCount--;
        legacyTicks -= kill.ticks;

        if (legacyCount == 0)
        {
            legacyRecent = 0;
            legacyBest.clear();
        }
        else if (legacyCount == 1 && legacyTicks <= Integer.MAX_VALUE)
        {
            // With just one legacy kill left, its time is exactly recoverable.
            legacyRecent = (int) legacyTicks;
            legacyBest.clear();
            legacyBest.add(legacyRecent);
        }
        else if (legacyRecent == kill.ticks)
        {
            // The old storage did not retain chronological history.
            // We cannot identify the previous most recent kill reliably.
            legacyRecent = 0;
        }

        version = NEXT_VERSION.incrementAndGet();
        return true;
    }

    public int getKillCount()
    {
        return legacyCount + history.size();
    }

    public int getMostRecentKill()
    {
        return history.isEmpty() ? legacyRecent : history.get(history.size() - 1);
    }

    public int getPersonalBest()
    {
        List<Integer> best = getFastestKills();
        return best.isEmpty() ? 0 : best.get(0);
    }

    public List<Integer> getFastestKills()
    {
        List<Integer> best = new ArrayList<>();
        for (RankedKill kill : getRankedKills())
        {
            best.add(kill.ticks);
        }
        return best;
    }

    private List<RankedKill> getRankedKills()
    {
        List<RankedKill> ranked = new ArrayList<>();
        // Stable ordering: older entries first when times are identical.
        for (int i = 0; i < legacyBest.size(); i++)
        {
            addRanked(ranked, new RankedKill(legacyBest.get(i), i, true));
        }
        for (int i = 0; i < history.size(); i++)
        {
            int ticks = history.get(i);
            if (ranked.size() < 3 || ticks < ranked.get(2).ticks)
            {
                addRanked(ranked, new RankedKill(ticks, i, false));
            }
        }
        return ranked;
    }

    private static void addRanked(List<RankedKill> ranked, RankedKill kill)
    {
        ranked.add(kill);
        ranked.sort(Comparator.comparingInt(entry -> entry.ticks));
        if (ranked.size() > 3)
        {
            ranked.remove(3);
        }
    }

    private static final class RankedKill
    {
        private final int ticks;
        private final int index;
        private final boolean legacy;

        private RankedKill(int ticks, int index, boolean legacy)
        {
            this.ticks = ticks;
            this.index = index;
            this.legacy = legacy;
        }
    }

    public double getAverageTicks()
    {
        long sum = legacyTicks;
        for (int ticks : history)
        {
            sum += ticks;
        }
        return getKillCount() == 0 ? 0 : (double) sum / getKillCount();
    }

    public double getKillsPerHour()
    {
        double seconds = getAverageTicks() * 0.6;
        return seconds <= 0 ? 0 : 3600 / seconds;
    }

    public String serialize()
    {
        // v3 allows fewer legacy best times and an unknown legacy recent time.
        boolean needsV3 = legacyBest.size() < Math.min(3, legacyCount)
                || (legacyCount > 0 && legacyRecent == 0);
        StringBuilder data = new StringBuilder(needsV3 ? "v3;" : "v2;")
                .append(legacyCount).append(',')
                .append(legacyTicks).append(',')
                .append(legacyRecent);
        for (int ticks : legacyBest)
        {
            data.append(',').append(ticks);
        }
        data.append(';');
        for (int ticks : history)
        {
            data.append(ticks).append(',');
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
            boolean v3 = data.startsWith("v3;");
            boolean versioned = v3 || data.startsWith("v2;");
            String[] sections = versioned ? data.split(";", -1) : new String[]{"", data, ""};
            if (sections.length != 3)
            {
                return null;
            }
            String[] fields = sections[1].split(",");
            if (fields.length < 3 || fields.length > 6)
            {
                return null;
            }

            KillStatistics stats = new KillStatistics();
            stats.legacyCount = Integer.parseInt(fields[0]);
            stats.legacyTicks = Long.parseLong(fields[1]);
            stats.legacyRecent = Integer.parseInt(fields[2]);

            int maxBest = Math.min(3, stats.legacyCount);
            int bestCount = fields.length - 3;
            if (stats.legacyCount < 0 || stats.legacyTicks < stats.legacyCount
                    || bestCount > maxBest || (!v3 && bestCount != maxBest)
                    || stats.legacyRecent < 0 || stats.legacyRecent > stats.legacyTicks
                    || (!v3 && stats.legacyCount > 0 && stats.legacyRecent == 0)
                    || (stats.legacyCount == 0 && (stats.legacyTicks != 0 || stats.legacyRecent != 0)))
            {
                return null;
            }

            for (int i = 3; i < fields.length; i++)
            {
                int ticks = Integer.parseInt(fields[i]);
                if (ticks <= 0 || ticks > stats.legacyTicks)
                {
                    return null;
                }
                stats.legacyBest.add(ticks);
            }
            Collections.sort(stats.legacyBest);

            if (!sections[2].isEmpty())
            {
                for (String value : sections[2].split(","))
                {
                    int ticks = Integer.parseInt(value);
                    if (ticks <= 0)
                    {
                        return null;
                    }
                    stats.history.add(ticks);
                }
            }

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
        return String.format(Locale.ROOT, "%02d:%02d.%d", tenths / 600, (tenths / 10) % 60, tenths % 10);
    }
}
