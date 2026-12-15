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
import net.runelite.api.events.ProjectileMoved;
import net.runelite.api.Projectile;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.Hitsplat;
import net.runelite.api.HitsplatID;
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

    private NPC pendingTarget;
    private int pendingTargetTick;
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

    @Inject
    private net.runelite.client.game.NPCManager npcManager;

    private NPC healthProbeNpc;
    private int healthProbeTick;
    private int healthProbeDamage;
    private int healthProbeHits;
    private boolean healthProbeOtherDamage;

    private void reportHealthProbe(String phase)
    {
        NPC npc = healthProbeNpc;
        if (npc == null) return;
        Integer max = npcManager.getHealth(npc.getId());
        int ratio = npc.getHealthRatio(), scale = npc.getHealthScale();
        String verdict = "UNKNOWN";
        String range = "unknown";
        if (max != null && max > 0 && scale > 1 && ratio >= 0 && ratio <= scale)
        {
            // Conservative bounds for the usual quantized health bar.
            long low = ratio == 0 ? 0 : Math.max(1, (long) (ratio - 1) * max / (scale - 1));
            long high = ratio == 0 ? 0 : Math.min(max, ((long) ratio * max + scale - 2) / (scale - 1));
            range = (low + healthProbeDamage) + ".." + (high + healthProbeDamage);
            if (!healthProbeOtherDamage && healthProbeHits == 1)
                verdict = high + healthProbeDamage < max ? "POSSIBLY_INJURED" : "FULL_HEALTH_POSSIBLE";
        }
        log.info("TTK_HEALTH {} tick={} npc={} index={} maxHP={} firstHit={} hp={}/{} estimatedStartingHP={} verdict={} hits={} otherDamage={} currentEligibility={}",
                phase, client.getTickCount(), npc.getName(), npc.getIndex(), max, healthProbeDamage,
                ratio, scale, range, verdict, healthProbeHits, healthProbeOtherDamage, eligibleKill);
    }

    private boolean playerDamagedNpc;
    private boolean eligibleKill;
    private String invalidReason;
    private String rejectedNpcName;
    private long rejectedAtNanos;
    private WorldPoint lastPosition;
    private final Map<Projectile, Integer> seenProjectiles = new java.util.IdentityHashMap<>();
    private final Map<Projectile, Integer> debugProjectiles = new java.util.IdentityHashMap<>();
    private final Set<NPC> interruptedNpcs = new HashSet<>();
    private final Set<String> interruptedIdentities = new HashSet<>();
    private final Map<NPC, Boolean> priorHealth = new HashMap<>();
    private void traceNpc(String event, NPC npc)
    {
        if (npc == null) return;
        log.info("TTK_TRACE {} tick={} world={} name={} id={} index={} object={} location={} hp={}/{} prior={} interruptedObject={} damaged={} eligible={} savedIdentities={}",
                event, client.getTickCount(), client.getWorld(), npc.getName(), npc.getId(), npc.getIndex(),
                System.identityHashCode(npc), npc.getWorldLocation(), npc.getHealthRatio(), npc.getHealthScale(),
                priorHealth.get(npc), interruptedNpcs.contains(npc), damagedNpcs.contains(npc), eligibleKill, interruptedIdentities);
    }

    private String npcIdentity(NPC npc) {
        return client.getWorld() + ":" + npc.getId() + ":" + npc.getIndex();
    }

    public boolean isShowingRejectedKill()
    {
        return rejectedNpcName != null && activeNpc == null
                && System.nanoTime() - rejectedAtNanos < 6_000_000_000L;
    }
    public String getRejectedNpcName() { return rejectedNpcName; }
    public String getInvalidReason() { return invalidReason; }

    private void invalidate(String reason, boolean stop)
    {
        if (activeNpc == null) return;
        interruptedNpcs.add(activeNpc);
        interruptedIdentities.add(npcIdentity(activeNpc));
        traceNpc("INVALIDATE " + reason, activeNpc);
        if (eligibleKill || invalidReason == null)
        {
            invalidReason = reason;
            client.addChatMessage(ChatMessageType.GAMEMESSAGE, "",
                    "[Time To Kill] Kill ineligible: " + reason, null);
        }
        eligibleKill = false;
        if (stop)
        {
            rejectedNpcName = activeNpcName;
            rejectedAtNanos = System.nanoTime();
            resetTimer();
        }
        refreshPanel();
    }

    private void checkMovement()
    {
        if (client.getLocalPlayer() == null) return;
        WorldPoint now = client.getLocalPlayer().getWorldLocation();
        if (lastPosition != null && now != null && activeNpc != null
                && (now.getPlane() != lastPosition.getPlane()
                || now.distanceTo2D(lastPosition) > 3))
        {
            invalidate("Teleported / relocated", true);
        }
        lastPosition = now;
    }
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
                || !("Attack".equalsIgnoreCase(event.getMenuOption())
                || "WIDGET_TARGET_ON_NPC".equals(event.getMenuAction().name())))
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

        traceNpc("CLICK", npc);
        log.info("TTK_HEALTH BEFORE_ATTACK npc={} index={} maxHP={} hp={}/{}", npc.getName(), npc.getIndex(), npcManager.getHealth(npc.getId()), npc.getHealthRatio(), npc.getHealthScale());
        pendingTarget = npc;
        pendingTargetTick = client.getTickCount();
        selectedNpcName = npc.getName();

        refreshPanel();
    }

    private void beginCombat(NPC npc, boolean fromHitsplat)
    {
        if (npc.getName() == null || !ensureProfileLoaded()) return;
        if (npc == activeNpc) return;
        traceNpc("BEGIN fromHitsplat=" + fromHitsplat, npc);
        if (activeNpc != null) invalidate("Switched target", true);
        clearCompletedKill();
        rejectedNpcName = null;
        invalidReason = null;
        healthProbeNpc = null;
        activeNpc = npc;
        activeNpcName = npc.getName();
        selectedNpcName = activeNpcName;
        startTick = client.getTickCount();
        lastCombatTick = startTick;
        playerDamagedNpc = false;
        int ratio = npc.getHealthRatio();
        int scale = npc.getHealthScale();
        eligibleKill = true;
        if (interruptedNpcs.contains(npc) || damagedNpcs.contains(npc))
            invalidate("Previously damaged or interrupted", false);
        else if (Boolean.TRUE.equals(priorHealth.get(npc)) || (!fromHitsplat && ratio >= 0 && scale > 0 && ratio < scale)
                || interruptedIdentities.contains(npcIdentity(npc)))
            invalidate("NPC already injured", false);
        traceNpc("BEGIN RESULT", npc);
        refreshPanel();
    }

    @Subscribe
    public void onProjectileMoved(ProjectileMoved event)
    {
        if (client.getGameState() != GameState.LOGGED_IN || client.getLocalPlayer() == null) return;
        checkMovement();
        Projectile projectile = event.getProjectile();
        int debugCycle = client.getGameCycle();
        debugProjectiles.entrySet().removeIf(e -> e.getValue() < debugCycle);
        if (debugProjectiles.putIfAbsent(projectile, projectile.getEndCycle()) == null)
        {
            var local = client.getLocalPlayer();
            var source = projectile.getSourceActor();
            var target = projectile.getTargetActor();
            boolean originMatch = projectile.getSourcePoint() != null
                    && local.getWorldLocation().getPlane() == projectile.getSourcePoint().getPlane()
                    && local.getWorldLocation().distanceTo2D(projectile.getSourcePoint()) <= 2;
            boolean interactionMatch = target != null && local.getInteracting() == target;
            boolean accepted = target instanceof NPC && (source == local
                    || (source == null && originMatch && (interactionMatch
                    || (target == pendingTarget && client.getTickCount() - pendingTargetTick <= 8))));
        }
        if (!(projectile.getTargetActor() instanceof NPC)) return;
        NPC npc = (NPC) projectile.getTargetActor();
        var player = client.getLocalPlayer();
        // Some projectiles have no source actor. Require matching origin and target.
        boolean owned = projectile.getSourceActor() == player;
        if (!owned && projectile.getSourceActor() == null)
        {
            WorldPoint origin = projectile.getSourcePoint();
            WorldPoint position = player.getWorldLocation();
            owned = origin != null && position.getPlane() == origin.getPlane()
                    && position.distanceTo2D(origin) <= 2
                    && (player.getInteracting() == npc
                    || (pendingTarget == npc && client.getTickCount() - pendingTargetTick <= 8));
        }
        if (!owned) return;
        int cycle = client.getGameCycle();
        seenProjectiles.entrySet().removeIf(e -> e.getValue() < cycle);
        if (seenProjectiles.putIfAbsent(projectile, projectile.getEndCycle()) != null) return;
        // Accept first observation, not only the first two client cycles.
        log.debug("Outgoing projectile {} to {} at tick {}", projectile.getId(), npc.getName(), client.getTickCount());
        beginCombat(npc, false);
        if (npc == activeNpc) lastCombatTick = client.getTickCount();
    }

    @Subscribe
    public void onHitsplatApplied(HitsplatApplied event)
    {
        if (!(event.getActor() instanceof NPC) || !ensureProfileLoaded()) return;
        checkMovement();
        NPC npc = (NPC) event.getActor();
        Hitsplat hit = event.getHitsplat();
        int type = hit.getHitsplatType();
        boolean direct = type == HitsplatID.BLOCK_ME
                || type == HitsplatID.DAMAGE_ME
                || type == HitsplatID.DAMAGE_ME_CYAN
                || type == HitsplatID.DAMAGE_ME_ORANGE
                || type == HitsplatID.DAMAGE_ME_YELLOW
                || type == HitsplatID.DAMAGE_ME_WHITE
                || type == HitsplatID.DAMAGE_ME_POISE
                || type == HitsplatID.DAMAGE_MAX_ME
                || type == HitsplatID.DAMAGE_MAX_ME_CYAN
                || type == HitsplatID.DAMAGE_MAX_ME_ORANGE
                || type == HitsplatID.DAMAGE_MAX_ME_YELLOW
                || type == HitsplatID.DAMAGE_MAX_ME_WHITE
                || type == HitsplatID.DAMAGE_MAX_ME_POISE;

        if (healthProbeNpc == npc && hit.getAmount() > 0)
        {
            healthProbeHits++;
            if (!(direct && hit.isMine())) healthProbeOtherDamage = true;
        }
        if (direct && hit.isMine())
        {
            beginCombat(npc, true);
            if (activeNpc == npc)
            {
                lastCombatTick = client.getTickCount();
                if (hit.getAmount() > 0 && !playerDamagedNpc)
                {
                    healthProbeNpc = npc;
                    healthProbeTick = client.getTickCount();
                    healthProbeDamage = hit.getAmount();
                    healthProbeHits = 1;
                    healthProbeOtherDamage = false;
                    reportHealthProbe("FIRST_HIT");
                }
                if (hit.getAmount() > 0) playerDamagedNpc = true;
            }
        }
        if (hit.getAmount() > 0) damagedNpcs.add(npc);
    }

    @Subscribe
    public void onActorDeath(ActorDeath event)
    {
        if (event.getActor() == client.getLocalPlayer())
        {
            log.info("TTK_TRACE PLAYER DEATH active={}", activeNpcName);
            traceNpc("PLAYER DEATH", activeNpc);
            clearCompletedKill();
            invalidate("Player died", true);
            refreshPanel();
            return;
        }

        if (event.getActor() instanceof NPC) {
            NPC dead = (NPC) event.getActor();
            if (healthProbeNpc == dead) reportHealthProbe("NPC_DEATH");
            traceNpc("NPC DEATH", dead);
            interruptedIdentities.remove(npcIdentity(dead));
            priorHealth.remove(dead);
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

        checkMovement();
        if (activeNpc == null) return;

        int ticks = Math.max(
                1,
                client.getTickCount() - startTick
        );

        String npcName = activeNpcName;
        boolean validKill = playerDamagedNpc && eligibleKill;

        if (!validKill) { invalidate("No confirmed player damage", true); if (event.getActor() instanceof NPC) interruptedIdentities.remove(npcIdentity((NPC) event.getActor())); }
        else resetTimer();

        if (!validKill)
        {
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
        if (healthProbeNpc != null)
        {
            reportHealthProbe("GAME_TICK");
            if (client.getTickCount() - healthProbeTick >= 2) healthProbeNpc = null;
        }
        for (NPC npc : client.getNpcs()) {
            int ratio = npc.getHealthRatio(), scale = npc.getHealthScale();
            if (ratio >= 0 && scale > 0) {
                priorHealth.put(npc, ratio < scale);
                if (ratio == scale && npc != activeNpc && interruptedIdentities.remove(npcIdentity(npc)))
                    traceNpc("CLEARED IDENTITY FULL HEALTH", npc);
            }
        }
        checkMovement();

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

                invalidate("Combat abandoned", true);
            }
        }

        refreshPanel();
    }

    @Subscribe
    public void onNpcDespawned(NpcDespawned event)
    {
        if (event.getNpc() == activeNpc || interruptedNpcs.contains(event.getNpc())) traceNpc("DESPAWN", event.getNpc());
        if (healthProbeNpc == event.getNpc()) healthProbeNpc = null;
        if (pendingTarget == event.getNpc()) pendingTarget = null;
        priorHealth.remove(event.getNpc());
        damagedNpcs.remove(event.getNpc());
        interruptedNpcs.remove(event.getNpc());
        if (event.getNpc() == activeNpc)
        {
            invalidate("NPC despawned", true);
            interruptedNpcs.remove(event.getNpc());
            refreshPanel();
        }
    }

    @Subscribe
    public void onGameStateChanged(GameStateChanged event)
    {
        GameState state = event.getGameState();
        log.info("TTK_TRACE GAME STATE {} savedIdentities={}", state, interruptedIdentities);

        if (state == GameState.LOGIN_SCREEN
                || state == GameState.HOPPING
                || state == GameState.CONNECTION_LOST)
        {
            invalidate("Session interrupted", true);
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
        log.info("TTK_TRACE CLEAR ACCOUNT savedIdentities={}", interruptedIdentities);
        clearCompletedKill();
        resetTimer();
        damagedNpcs.clear();
        interruptedNpcs.clear();
        interruptedIdentities.clear();
        priorHealth.clear();
        healthProbeNpc = null;
        seenProjectiles.clear();
        debugProjectiles.clear();
        lastPosition = null;
        pendingTarget = null;
        pendingTargetTick = 0;
        rejectedNpcName = null;
        invalidReason = null;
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

    public void deleteKill(String npc, int index, long expectedVersion) {
        String profile = configManager.getRSProfileKey();
        clientThread.invoke(() -> {
            if (profile == null || !profile.equals(configManager.getRSProfileKey()) || !ensureProfileLoaded()) return;
            KillStatistics stats = statistics.get(npc);
            if (stats == null || !stats.deleteKill(index, expectedVersion)) return;
            if (stats.getKillCount() == 0) {
                statistics.remove(npc);
                configManager.unsetRSProfileConfiguration(CONFIG_GROUP, getStatisticsKey(npc));
            } else saveStatistics(npc, stats);
            if (npc.equals(completedNpcName)) clearCompletedKill();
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
        String reason = (activeNpc != null && !eligibleKill || isShowingRejectedKill()) ? invalidReason : null;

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

        List<Integer> history = stats == null ? Collections.emptyList() : stats.getHistory();
        int legacy = stats == null ? 0 : stats.getLegacyCount();
        long version = stats == null ? 0 : stats.getVersion();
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
                    overlayEnabled,
                    reason, history, legacy, version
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
