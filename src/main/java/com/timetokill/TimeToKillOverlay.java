package com.timetokill;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Graphics2D;
import java.util.Locale;
import javax.inject.Inject;
import net.runelite.client.ui.overlay.OverlayPanel;
import net.runelite.client.ui.overlay.OverlayPosition;
import net.runelite.client.ui.overlay.components.LineComponent;
import net.runelite.client.ui.overlay.components.TitleComponent;

public class TimeToKillOverlay extends OverlayPanel
{
    private final TimeToKillPlugin plugin;
    private final TimeToKillConfig config;
    @Inject public TimeToKillOverlay(TimeToKillPlugin plugin, TimeToKillConfig config)
    {
        this.plugin = plugin;
        this.config = config;
        setPosition(OverlayPosition.TOP_LEFT);
    }
    @Override public Dimension render(Graphics2D graphics)
    {
        panelComponent.getChildren().clear();
        boolean running = plugin.isTimerRunning();
        boolean rejected = plugin.isShowingRejectedKill();
        boolean completed = plugin.isShowingCompletedKill();
        if (!config.showOverlay() || (!running && !completed && !rejected && !config.keepVisible())) return null;
        String name = running ? plugin.getActiveNpcName() : completed ? plugin.getCompletedNpcName() : rejected ? plugin.getRejectedNpcName() : plugin.getSelectedNpcName();
        if (name == null) return null;
        panelComponent.setPreferredSize(new Dimension(180, 0));
        panelComponent.setBackgroundColor(new Color(25, 25, 25, 210));
        if (config.showNpcName()) panelComponent.getChildren().add(TitleComponent.builder().text(name).color(Color.ORANGE).build());
        String reason = (running || rejected) ? plugin.getInvalidReason() : null;
        if (reason != null) {
            line("Kill:", "Ineligible", Color.RED);
        }
        else if (config.showCurrent()) line(completed ? "Finished:" : "Current:", running ? KillStatistics.formatTime(plugin.getCurrentTicks()) : completed ? KillStatistics.formatTime(plugin.getCompletedTicks()) : "--", Color.WHITE);
        KillStatistics stats = plugin.getStatistics(name);
        boolean recorded = stats != null && stats.getKillCount() > 0;
        if (config.showPersonalBest()) line("Personal best:", recorded ? KillStatistics.formatTime(stats.getPersonalBest()) : "--", Color.GREEN);
        if (config.showAverage()) line("Average:", recorded ? KillStatistics.formatTime(stats.getAverageTicks()) : "--", Color.WHITE);
        if (config.showRecent()) line("Most recent:", recorded ? KillStatistics.formatTime(stats.getMostRecentKill()) : "--", Color.WHITE);
        if (config.showHourly()) line("Kills/hr (est.):", recorded ? String.format(Locale.ROOT, "%.1f", stats.getKillsPerHour()) : "--", Color.WHITE);
        if (config.showCount()) line("Recorded kills:", recorded ? String.valueOf(stats.getKillCount()) : "0", Color.WHITE);
        return panelComponent.getChildren().isEmpty() ? null : super.render(graphics);
    }
    private void line(String label, String value, Color color)
    {
        panelComponent.getChildren().add(LineComponent.builder().left(label).right(value).rightColor(color).build());
    }
}
