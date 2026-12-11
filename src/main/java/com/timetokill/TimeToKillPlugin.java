package com.timetokill;

import com.google.inject.Provides;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import net.runelite.client.events.ChatboxInput;
import java.util.Locale;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javax.inject.Inject;
import javax.swing.SwingUtilities;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.ChatMessageType;
import net.runelite.api.Client;
import net.runelite.api.GameState;
import net.runelite.api.NPC;
import net.runelite.api.events.ActorDeath;
import net.runelite.api.events.GameStateChanged;
import net.runelite.api.events.GameTick;
import net.runelite.api.events.MenuOptionClicked;
import net.runelite.api.events.NpcDespawned;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.Subscribe;
import net.runelite.client.events.RuneScapeProfileChanged;
import net.runelite.client.plugins.Plugin;
import net.runelite.client.plugins.PluginDescriptor;
import net.runelite.client.ui.ClientToolbar;
import net.runelite.client.ui.NavigationButton;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.api.events.AnimationChanged;
import net.runelite.api.events.HitsplatApplied;
import java.util.Set;
import java.util.HashSet;

@Slf4j
@PluginDescriptor(
        name = "Time To Kill",
        description = "Tracks NPC kill times and personal records.",
        tags = {"combat", "timer", "kill", "statistics"}
)
public class TimeToKillPlugin extends Plugin
{
    private static final String CONFIG_GROUP = "timetokill";
    private static final String STATS_PREFIX = "stats_";

    @Inject
    private Client client;

    @Inject
    private ClientThread clientThread;

    @Inject
    private TimeToKillConfig config;

    @Inject
    private ConfigManager configManager;

    @Inject
    private ClientToolbar clientToolbar;

    @Inject
    private OverlayManager overlayManager;

    @Inject
    private TimeToKillOverlay overlay;

    private volatile TimeToKillPanel panel;
    private NavigationButton navigationButton;

    private NPC activeNpc;
    private String activeNpcName;
    private String selectedNpcName;
    private String loadedProfile;

    private int startTick;
    private String completedNpcName;
    private int completedTicks;
    private long completedAtNanos;

    public boolean isShowingCompletedKill()
    {
        return completedNpcName != null && !isTimerRunning()
                && System.nanoTime() - completedAtNanos < 6_000_000_000L;
    }

    public String getCompletedNpcName() { return completedNpcName; }
    public int getCompletedTicks() { return completedTicks; }

    private void clearCompletedKill()
    {
        completedNpcName = null;
        completedTicks = 0;
        completedAtNanos = 0;
    }

    private boolean playerDamagedNpc;
    private boolean eligibleKill;
    private final Set<NPC> damagedNpcs = new HashSet<>();
    private int lastCombatTick;
    private static final int ABANDONED_COMBAT_TICKS = 50;

    private final Map<String, KillStatistics> statistics =
            new HashMap<>();

    @Override
    protected void startUp()
    {
        panel = new TimeToKillPanel(this);

        navigationButton = NavigationButton.builder()
                .tooltip("Time To Kill")
                .icon(createSidebarIcon())
                .priority(8)
                .panel(panel)
                .build();

        clientToolbar.addNavigation(navigationButton);
        overlayManager.add(overlay);

        clientThread.invoke(() ->
        {
            ensureProfileLoaded();
            refreshPanel();
        });

        log.debug("Time To Kill started");
    }

    @Override
    protected void shutDown()
    {
        overlayManager.remove(overlay);

        if (navigationButton != null)
        {
            clientToolbar.removeNavigation(navigationButton);
        }

        panel = null;
        navigationButton = null;

        clientThread.invoke(() ->
        {
            clearAccountData();
        });
    }

    @Subscribe
    public void onMenuOptionClicked(MenuOptionClicked event)
    {
        if (event.isConsumed()
                || client.getGameState() != GameState.LOGGED_IN
                || !"Attack".equalsIgnoreCase(event.getMenuOption()))
        {
            return;
        }

        if (!ensureProfileLoaded())
        {
            return;
        }

        NPC npc = event.getMenuEntry().getNpc();

        if (npc == null || npc.getName() == null)
        {
            return;
        }

        selectedNpcName = npc.getName();

        refreshPanel();
    }

    @Subscribe
    public void onAnimationChanged(AnimationChanged event)
    {
        if (client.getGameState() != GameState.LOGGED_IN
                || client.getLocalPlayer() == null
                || event.getActor() != client.getLocalPlayer())
        {
            return;
        }

        if (!(client.getLocalPlayer().getInteracting() instanceof NPC))
        {
            return;
        }

        NPC npc = (NPC) client.getLocalPlayer().getInteracting();

        int animation = client.getLocalPlayer().getAnimation();

        log.debug("Combat target: {}, animation: {}",
                npc.getName(), animation);

        if (!AttackAnimations.isAttack(animation))
        {
            return;
        }

        if (!ensureProfileLoaded())
        {
            return;
        }

        if (npc.getName() == null)
        {
            return;
        }

        if (npc == activeNpc)
        {
            lastCombatTick = client.getTickCount();
            return;
        }

        clearCompletedKill();
        activeNpc = npc;
        activeNpcName = npc.getName();
        selectedNpcName = activeNpcName;

        startTick = client.getTickCount();
        lastCombatTick = startTick;
        playerDamagedNpc = false;

        int healthRatio = npc.getHealthRatio();
        int healthScale = npc.getHealthScale();
        boolean injured = healthRatio >= 0 && healthScale > 0
                && healthRatio < healthScale;
        eligibleKill = !injured && !damagedNpcs.contains(npc);

        refreshPanel();

        log.debug("Started combat timer for {}",
                activeNpcName);
    }
    @Subscribe
    public void onHitsplatApplied(HitsplatApplied event)
    {
        if (!(event.getActor() instanceof NPC))
        {
            return;
        }

        NPC npc = (NPC) event.getActor();
        if (event.getHitsplat().getAmount() > 0)
        {
            damagedNpcs.add(npc);
        }

        if (npc != activeNpc)
        {
            return;
        }

        if (event.getHitsplat().isMine())
        {
            lastCombatTick = client.getTickCount();

            if (event.getHitsplat().getAmount() > 0)
            {
                playerDamagedNpc = true;
            }
        }
    }

    @Subscribe
    public void onActorDeath(ActorDeath event)
    {
        if (event.getActor() == client.getLocalPlayer())
        {
            clearCompletedKill();
            resetTimer();
            refreshPanel();
            return;
        }

        if (activeNpc == null
                || event.getActor() != activeNpc)
        {
            return;
        }

        if (!ensureProfileLoaded() || activeNpc == null)
        {
            return;
        }

        int ticks = Math.max(
                1,
                client.getTickCount() - startTick
        );

        String npcName = activeNpcName;
        boolean validKill = playerDamagedNpc && eligibleKill;

        resetTimer();

        if (!validKill)
        {
            client.addChatMessage(ChatMessageType.GAMEMESSAGE, "",
                    "Kill not recorded: Ineligible combat attempt.", null);
            refreshPanel();
            return;
        }

        if (npcName == null)
        {
            refreshPanel();
            return;
        }

        KillStatistics stats = statistics.computeIfAbsent(
                npcName,
                name -> new KillStatistics()
        );

        int previousBest = stats.getPersonalBest();
        boolean personalBest = stats.recordKill(ticks);

        saveStatistics(npcName, stats);
        completedTicks = ticks;
        completedAtNanos = System.nanoTime();
        completedNpcName = npcName;

        String message = npcName + " kill time: "
                + KillStatistics.formatTime(ticks);

        if (personalBest && config.announcePersonalBest())
        {
            message = "New personal best! "
                    + npcName + ": "
                    + KillStatistics.formatTime(ticks);

            if (previousBest > 0)
            {
                message += " (Improved by "
                        + KillStatistics.formatTime(
                        previousBest - ticks
                )
                        + ")";
            }
        }

        client.addChatMessage(
                ChatMessageType.GAMEMESSAGE,
                "",
                message,
                null
        );

        refreshPanel();

        log.debug("Recorded {} kill in {} ticks", npcName, ticks);
    }

    @Subscribe
    public void onGameTick(GameTick event)
    {
        ensureProfileLoaded();

        if (activeNpc != null
                && client.getLocalPlayer() != null)
        {
            boolean interacting =
                    client.getLocalPlayer().getInteracting()
                            == activeNpc;

            int inactiveTicks =
                    client.getTickCount() - lastCombatTick;

            if (!interacting
                    && inactiveTicks >= ABANDONED_COMBAT_TICKS)
            {
                log.debug("Abandoned combat with {}",
                        activeNpcName);

                resetTimer();
            }
        }

        refreshPanel();
    }

    @Subscribe
    public void onNpcDespawned(NpcDespawned event)
    {
        damagedNpcs.remove(event.getNpc());
        if (event.getNpc() == activeNpc)
        {
            resetTimer();
            refreshPanel();
        }
    }

    @Subscribe
    public void onGameStateChanged(GameStateChanged event)
    {
        GameState state = event.getGameState();

        if (state == GameState.LOGIN_SCREEN
                || state == GameState.HOPPING
                || state == GameState.CONNECTION_LOST)
        {
            clearAccountData();
        }
        else if (state == GameState.LOGGED_IN)
        {
            ensureProfileLoaded();
        }

        refreshPanel();
    }

    @Subscribe
    public void onRuneScapeProfileChanged(
            RuneScapeProfileChanged event)
    {
        clientThread.invoke(() ->
        {
            clearAccountData();
            ensureProfileLoaded();
            refreshPanel();
        });
    }

    private boolean ensureProfileLoaded()
    {
        if (client.getGameState() != GameState.LOGGED_IN)
        {
            return false;
        }

        String profile = configManager.getRSProfileKey();

        if (profile == null || profile.isEmpty())
        {
            clearAccountData();
            return false;
        }

        if (profile.equals(loadedProfile))
        {
            return true;
        }

        clearAccountData();

        loadedProfile = profile;

        loadStatistics();

        return true;
    }

    private void loadStatistics()
    {
        if (loadedProfile == null)
        {
            return;
        }

        List<String> keys =
                configManager.getRSProfileConfigurationKeys(
                        CONFIG_GROUP,
                        loadedProfile,
                        STATS_PREFIX
                );

        for (String fullKey : keys)
        {
            int separator = fullKey.lastIndexOf('.');

            String key = separator >= 0
                    ? fullKey.substring(separator + 1)
                    : fullKey;

            if (!key.startsWith(STATS_PREFIX))
            {
                continue;
            }

            try
            {
                String npcName = decodeNpcName(
                        key.substring(STATS_PREFIX.length())
                );

                String data =
                        configManager.getRSProfileConfiguration(
                                CONFIG_GROUP,
                                key
                        );

                KillStatistics stats =
                        KillStatistics.deserialize(data);

                if (stats != null && !npcName.isEmpty())
                {
                    statistics.put(npcName, stats);
                }
            }
            catch (IllegalArgumentException e)
            {
                log.debug("Unable to load saved kill statistics", e);
            }
        }

        List<String> names =
                new ArrayList<>(statistics.keySet());

        Collections.sort(names);

        String lastNpc =
                configManager.getRSProfileConfiguration(
                        CONFIG_GROUP,
                        "lastNpc"
                );

        if (lastNpc != null && statistics.containsKey(lastNpc))
        {
            selectedNpcName = lastNpc;
        }
        else if (!names.isEmpty())
        {
            selectedNpcName = names.get(0);
        }

        log.debug("Loaded statistics for {} NPCs", statistics.size());
    }

    private void saveStatistics(
            String npcName,
            KillStatistics stats)
    {
        if (loadedProfile == null
                || !loadedProfile.equals(
                configManager.getRSProfileKey()))
        {
            return;
        }

        configManager.setRSProfileConfiguration(
                CONFIG_GROUP,
                getStatisticsKey(npcName),
                stats.serialize()
        );

        saveSelectedNpc();
    }

    private void saveSelectedNpc()
    {
        if (loadedProfile == null
                || !loadedProfile.equals(
                configManager.getRSProfileKey()))
        {
            return;
        }

        if (selectedNpcName == null)
        {
            configManager.unsetRSProfileConfiguration(
                    CONFIG_GROUP,
                    "lastNpc"
            );
        }
        else
        {
            configManager.setRSProfileConfiguration(
                    CONFIG_GROUP,
                    "lastNpc",
                    selectedNpcName
            );
        }
    }

    private String getStatisticsKey(String npcName)
    {
        return STATS_PREFIX
                + Base64.getUrlEncoder()
                .withoutPadding()
                .encodeToString(
                        npcName.getBytes(
                                StandardCharsets.UTF_8
                        )
                );
    }

    private String decodeNpcName(String encoded)
    {
        return new String(
                Base64.getUrlDecoder().decode(encoded),
                StandardCharsets.UTF_8
        );
    }

    private void clearAccountData()
    {
        clearCompletedKill();
        resetTimer();
        damagedNpcs.clear();
        statistics.clear();
        selectedNpcName = null;
        loadedProfile = null;
    }

    private void resetTimer()
    {
        activeNpc = null;
        activeNpcName = null;
        startTick = 0;
        lastCombatTick = 0;
        playerDamagedNpc = false;
        eligibleKill = false;
    }

    public boolean isTimerRunning()
    {
        return activeNpc != null;
    }

    public String getActiveNpcName()
    {
        return activeNpcName;
    }

    public int getCurrentTicks()
    {
        if (activeNpc == null)
        {
            return 0;
        }

        return Math.max(
                0,
                client.getTickCount() - startTick
        );
    }

    public KillStatistics getStatistics(String npcName)
    {
        return statistics.get(npcName);
    }

    public String getSelectedNpcName()
    {
        return selectedNpcName;
    }

    @Subscribe
    public void onChatboxInput(ChatboxInput event)
    {
        if (event.getChatType() != 0)
        {
            return;
        }
        String message = event.getValue().trim();
        if (!message.toLowerCase(Locale.ROOT).startsWith("!ttk "))
        {
            return;
        }
        String query = message.substring(5).trim();
        clientThread.invokeLater(() -> showPersonalBest(query));
    }

    private void showPersonalBest(String query)
    {
        if (!ensureProfileLoaded())
        {
            return;
        }
        String result = "No personal best recorded for " + query + ".";
        for (Map.Entry<String, KillStatistics> entry : statistics.entrySet())
        {
            if (entry.getKey().equalsIgnoreCase(query) && entry.getValue().getPersonalBest() > 0)
            {
                result = entry.getKey() + " personal best: " + KillStatistics.formatTime(entry.getValue().getPersonalBest());
                break;
            }
        }
        client.addChatMessage(ChatMessageType.GAMEMESSAGE, "", result, null);
    }

    public boolean isOverlayEnabled()
    {
        return config.showOverlay();
    }

    public void setOverlayEnabled(boolean enabled)
    {
        configManager.setConfiguration(
                CONFIG_GROUP,
                "showOverlay",
                enabled
        );
    }

    public void selectNpc(String npcName)
    {
        String expectedProfile = configManager.getRSProfileKey();

        clientThread.invoke(() ->
        {
            if (expectedProfile == null
                    || !expectedProfile.equals(
                    configManager.getRSProfileKey())
                    || !ensureProfileLoaded())
            {
                return;
            }

            selectedNpcName = npcName;
            saveSelectedNpc();
            refreshPanel();
        });
    }

    public void resetStatistics(String npcName)
    {
        String expectedProfile = configManager.getRSProfileKey();

        clientThread.invoke(() ->
        {
            if (expectedProfile == null
                    || !expectedProfile.equals(
                    configManager.getRSProfileKey())
                    || !ensureProfileLoaded())
            {
                return;
            }

            statistics.remove(npcName);

            configManager.unsetRSProfileConfiguration(
                    CONFIG_GROUP,
                    getStatisticsKey(npcName)
            );

            if (npcName.equals(selectedNpcName))
            {
                List<String> names =
                        new ArrayList<>(statistics.keySet());

                Collections.sort(names);

                selectedNpcName = activeNpcName != null
                        ? activeNpcName
                        : names.isEmpty() ? null : names.get(0);
            }

            saveSelectedNpc();
            refreshPanel();
        });
    }

    private void refreshPanel()
    {
        TimeToKillPanel currentPanel = panel;

        if (currentPanel == null)
        {
            return;
        }

        List<String> names =
                new ArrayList<>(statistics.keySet());

        if (activeNpcName != null
                && !names.contains(activeNpcName))
        {
            names.add(activeNpcName);
        }

        if (selectedNpcName != null
                && !names.contains(selectedNpcName))
        {
            names.add(selectedNpcName);
        }

        Collections.sort(names);

        String selected = selectedNpcName;
        String active = activeNpcName;
        int current = getCurrentTicks();

        KillStatistics stats = statistics.get(selected);

        int count = stats == null ? 0 : stats.getKillCount();
        int recent = stats == null ? 0 : stats.getMostRecentKill();

        double average =
                stats == null ? 0 : stats.getAverageTicks();

        double hourly =
                stats == null ? 0 : stats.getKillsPerHour();

        List<Integer> fastest =
                stats == null
                        ? Collections.emptyList()
                        : stats.getFastestKills();

        boolean overlayEnabled = config.showOverlay();

        SwingUtilities.invokeLater(() ->
        {
            if (panel != currentPanel)
            {
                return;
            }

            currentPanel.updatePanel(
                    names,
                    selected,
                    active,
                    current,
                    count,
                    recent,
                    average,
                    hourly,
                    fastest,
                    overlayEnabled
            );
        });
    }

    private BufferedImage createSidebarIcon()
    {
        BufferedImage image = new BufferedImage(
                32,
                32,
                BufferedImage.TYPE_INT_ARGB
        );

        Graphics2D g = image.createGraphics();

        try
        {
            g.setRenderingHint(
                    RenderingHints.KEY_ANTIALIASING,
                    RenderingHints.VALUE_ANTIALIAS_ON
            );

            g.setColor(Color.ORANGE);
            g.setStroke(new BasicStroke(2.5f));

            g.drawOval(5, 8, 22, 22);
            g.drawLine(16, 8, 16, 3);
            g.drawLine(12, 3, 20, 3);
            g.drawLine(24, 9, 27, 6);

            g.setColor(Color.WHITE);
            g.drawLine(16, 19, 16, 12);
            g.drawLine(16, 19, 22, 22);
        }
        finally
        {
            g.dispose();
        }

        return image;
    }

    @Provides
    TimeToKillConfig provideConfig(ConfigManager configManager)
    {
        return configManager.getConfig(TimeToKillConfig.class);
    }
}