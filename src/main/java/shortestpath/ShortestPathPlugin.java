package shortestpath;

import com.google.inject.*;
import java.awt.event.KeyEvent;
import java.util.*;
import lombok.extern.slf4j.Slf4j;
import net.runelite.api.*;
import net.runelite.api.coords.LocalPoint;
import net.runelite.api.events.*;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.api.gameval.InventoryID;
import net.runelite.api.gameval.VarbitID;
import net.runelite.api.widgets.Widget;
import net.runelite.client.callback.ClientThread;
import net.runelite.client.config.ConfigManager;
import net.runelite.client.eventbus.*;
import net.runelite.client.events.*;
import net.runelite.client.game.*;
import net.runelite.client.input.*;
import net.runelite.client.plugins.*;
import net.runelite.client.ui.*;
import net.runelite.client.ui.overlay.OverlayManager;
import net.runelite.client.util.ImageUtil;
import shortestpath.api.*;
import shortestpath.items.ItemStateService;
import shortestpath.overlay.*;
import shortestpath.pathfinder.PathfinderConfig;
import shortestpath.poh.PohService;
import shortestpath.presentation.PathAnnotator;
import shortestpath.sailing.SailingService;
import shortestpath.scheduler.*;
import shortestpath.settings.*;
import shortestpath.spirittree.SpiritTreeService;
import shortestpath.widgets.*;

@Slf4j
@SuppressWarnings("SameParameterValue")
@PluginDescriptor(name = "Shortest Path", description = "Draws the shortest path to a chosen destination on the map<br>"
	+
	"Right click on the world map or shift right click a tile to use", tags = {"pathfinder", "map", "waypoint",
	"navigation"})
public class ShortestPathPlugin extends Plugin
{
	protected static final String CONFIG_GROUP = "shortestpath";

	@Inject
	private Client client;
	@Inject
	private ClientThread clientThread;
	@Inject
	private ShortestPathConfig config;
	@Inject
	private ConfigManager configManager;
	private long activeConfigProfileId;
	@Inject
	private OverlayManager overlayManager;
	@Inject
	private PathTileOverlay pathOverlay;
	@Inject
	private PathMinimapOverlay pathMinimapOverlay;
	@Inject
	private PathMapOverlay pathMapOverlay;
	@Inject
	private PathMapTooltipOverlay pathMapTooltipOverlay;
	@Inject
	private BankItemHighlightOverlay bankItemHighlightOverlay;
	@Inject
	private SpellbookHighlightOverlay spellbookHighlightOverlay;
	@Inject
	private InventoryHighlightOverlay inventoryHighlightOverlay;
	@Inject
	private ScrollBookHighlightOverlay scrollBookHighlightOverlay;
	@Inject
	private KeyManager keyManager;
	@Inject
	private PohService pohService;
	@Inject
	private SpiritTreeService spiritTrees;
	@Inject
	private ItemStateService itemState;
	@Inject
	private SailingService sailing;
	@Inject
	private Settings settings;
	@Inject
	private PathScheduler scheduler;
	@Inject
	private RefreshCoordinator coordinator;
	@Inject
	private WidgetGeometry geometry;

	@Inject
	private GameWidgets gameWidgets;
	@Inject
	private PathAnnotator annotator;
	@Inject
	private PluginMessageHandler apiHandler;
	@Inject
	private MenuVerbs menuVerbs;
	@Inject
	private ClientToolbar clientToolbar;
	@Inject
	private ItemManager itemManager;
	@Inject
	private SpriteManager spriteManager;
	@Inject
	private EventBus eventBus;
	private ShortestPathPanel panel;
	private NavigationButton navButton;
	private PathfinderConfig pathfinderConfig;
	// Built in startUp — the overlay references it bundles are @Inject
	// fields, so the composite cannot exist before injection completes.
	private PluginOverlays pluginOverlays;
	/**
	 * Respawn varbit ids and the exact dialogue lines that confirm a respawn
	 * switch, each mapped to its respawn point (respawn-signals.tsv).
	 */
	private final Map<String, RespawnPoint> respawnSignals = new HashMap<>();
	// The ticks a respawn varbit last turned on and off
	private int respawnSetTick;
	private int respawnClearedTick;
	private final KeyListener clearPathKeylistener = new KeyListener()
	{
		@Override
		public void keyTyped(KeyEvent e)
		{
		}

		@Override
		public void keyPressed(KeyEvent e)
		{
			if (config.clearPathHotkey().matches(e))
			{
				scheduler.setTarget(WorldPointUtil.UNDEFINED);
			}
		}

		@Override
		public void keyReleased(KeyEvent e)
		{
		}
	};

	@Provides
	public ShortestPathConfig provideConfig(ConfigManager configManager)
	{
		return configManager.getConfig(ShortestPathConfig.class);
	}

	public PathAnnotator getPathAnnotator()
	{
		return annotator;
	}

	@Override
	protected void startUp() throws Exception
	{
		activeConfigProfileId = configManager.getProfile().getId();
		migrateRespawnPrifddinas();
		Util.each("/respawn-signals.tsv", (line, cols) -> respawnSignals.put(cols[1], RespawnPoint.valueOf(cols[0])));

		pathfinderConfig = new PathfinderConfig(client, config, settings);
		pathfinderConfig.setSpiritTreeService(spiritTrees);
		pathfinderConfig.setItemStateService(itemState);
		pathfinderConfig.setSailingService(sailing);
		scheduler.attach(pathfinderConfig, sailing, apiHandler);
		annotator.attach(pathfinderConfig);
		// The statics build reads only classpath resources, so it is safe to
		// warm on enable too — relying on the login transition alone left a
		// cold start for enables while already logged in.
		scheduler.prepareBackend();
		if (GameState.LOGGED_IN.equals(client.getGameState()))
		{
			// The profile load touches the same HashMaps the
			// queued refresh() iterates, so it must run on the client thread
			// too — doing it here on the EDT would race that refresh.
			clientThread.invokeLater(() ->
			{
				spiritTrees.loadFromProfile();
				pathfinderConfig.refresh();
			});
		}
		else
		{
			// No refresh is queued when logged out, so loading here is safe;
			// RuneScapeProfileChanged reloads once a profile is active anyway.
			spiritTrees.loadFromProfile();
		}

		pluginOverlays = new PluginOverlays(pathOverlay, pathMinimapOverlay,
			pathMapOverlay, pathMapTooltipOverlay, bankItemHighlightOverlay,
			spellbookHighlightOverlay, inventoryHighlightOverlay, scrollBookHighlightOverlay);
		pluginOverlays.register(overlayManager);

		keyManager.registerKeyListener(clearPathKeylistener);
		pohService.loadFromProfile();
		itemState.loadFromProfile();

		panel = new ShortestPathPanel(settings, client, clientThread, itemManager,
			spriteManager, itemState, eventBus, this);
		navButton = NavigationButton.builder()
			.tooltip("Shortest Path")
			.icon(ImageUtil.loadImageResource(ShortestPathPlugin.class, "/shortestpath/panel_icon.png"))
			.priority(5)
			.panel(panel)
			.build();
		if (config.showSidebarPanel())
		{
			clientToolbar.addNavigation(navButton);
		}
	}

	@Override
	protected void shutDown()
	{
		// The composite is built in startUp — a shutDown reached after a
		// failed startUp has nothing to unregister.
		if (pluginOverlays != null)
		{
			pluginOverlays.unregister(overlayManager);
		}

		scheduler.shutdown();

		keyManager.unregisterKeyListener(clearPathKeylistener);

		if (navButton != null)
		{
			clientToolbar.removeNavigation(navButton);
			navButton = null;
		}

		if (panel != null)
		{
			// The settings service is a singleton — release this panel's
			// listener registrations or they accumulate across enable cycles.
			panel.dispose();
			panel = null;
		}

		// Flush pending observations so the last tick's sample is not lost.
		spiritTrees.persistIfDirty();

		// The singleton survives restarts; drop the live bank ref so session
		// state cannot leak into the next enable.
		itemState.reset();
		// Same lifetime for the sailing snapshot — a stale aboard flag must
		// not greet the next session before its first refresh publishes.
		sailing.reset();
	}

	@Subscribe
	public void onConfigChanged(ConfigChanged event)
	{
		ConfigChange change = settings.onConfigChanged(event);
		if (change == null)
		{
			return;
		}

		if (configManager.getProfile().getId() != activeConfigProfileId)
		{
			return;
		}

		if ("showSidebarPanel".equals(change.getKey()))
		{
			syncSidebarButton();
		}

		coordinator.configChanged(change);
	}

	/**
	 * Adds or removes the sidebar navigation button to match the
	 * {@code showSidebarPanel} setting — the same live-toggle contract the
	 * other plugins' show-icon options follow.
	 */
	private void syncSidebarButton()
	{
		if (navButton == null)
		{
			return;
		}
		if (config.showSidebarPanel())
		{
			clientToolbar.addNavigation(navButton);
		}
		else
		{
			clientToolbar.removeNavigation(navButton);
		}
	}

	// The respawn point replaced the Prifddinas respawn toggle; carry it over once per profile
	private void migrateRespawnPrifddinas()
	{
		if (Boolean.parseBoolean(configManager.getConfiguration(CONFIG_GROUP, "respawnPrifddinas")))
		{
			settings.write("respawnPoint", RespawnPoint.PRIFDDINAS);
		}
		configManager.unsetConfiguration(CONFIG_GROUP, "respawnPrifddinas");
	}

	@Subscribe
	public void onProfileChanged(ProfileChanged event)
	{
		long profileId = configManager.getProfile().getId();
		if (profileId == activeConfigProfileId)
		{
			return;
		}

		activeConfigProfileId = profileId;
		migrateRespawnPrifddinas();
		// The new profile may carry a different sidebar-visibility value —
		// re-resolve the nav button.
		syncSidebarButton();
		if (pathfinderConfig == null)
		{
			return;
		}

		if (!coordinator.profileChanged())
		{
			clientThread.invokeLater(pathfinderConfig::refresh);
		}
	}

	@Subscribe
	public void onGameStateChanged(GameStateChanged event)
	{
		coordinator.gameStateChanged(event.getGameState(), client.getTickCount());
	}

	/**
	 * Refresh the pathfinder when the player hops worlds. The new world's type
	 * (e.g. seasonal) is what drives league-mode auto-detection in
	 * {@link shortestpath.leagues.LeagueModeState}, so we need a fresh
	 * {@code PathfinderConfig.refresh()} pass after every hop.
	 */
	@Subscribe
	public void onWorldChanged(WorldChanged event)
	{
		if (pathfinderConfig == null)
		{
			return;
		}
		coordinator.worldChanged(client.getTickCount());
	}

	@Subscribe
	public void onRuneScapeProfileChanged(RuneScapeProfileChanged event)
	{
		pohService.loadFromProfile();
		// The new profile may carry different persisted trees, so an in-flight
		// path computed against the old account's set must be redone — the
		// load declares that route-invalidating effect unconditionally.
		spiritTrees.loadFromProfile();
		// The last-seen bank snapshot is scoped per account — the new
		// profile's record replaces the previous account's.
		itemState.loadFromProfile();
	}

	@Subscribe
	public void onPluginMessage(PluginMessage event)
	{
		apiHandler.onPluginMessage(event);
	}

	@Subscribe
	public void onMenuOpened(MenuOpened event)
	{
		geometry.menuOpened(client.getMouseCanvasPosition());
	}

	@Subscribe
	public void onGameTick(GameTick tick)
	{
		pohService.refreshFromDialog();
		pohService.persistIfDirty();

		coordinator.gameTick(client.getTickCount());

		Player localPlayer = client.getLocalPlayer();

		// The service notes the player's region, samples the in-region patch
		// varbit once the region has settled, and flushes persistence; a
		// resolved change is declared to the coordinator, which owns the
		// restart decision.
		spiritTrees.onGameTick();

		if (localPlayer == null || scheduler.getActiveSearch() == null)
		{
			return;
		}

		LocalPoint boatPoint = WorldPointUtil.boatLocation(client, localPlayer);
		WorldEntity boatEntity = WorldPointUtil.boat(client, localPlayer);
		coordinator.offRouteTick(WorldPointUtil.fromLocalInstance(client, localPlayer),
			localPlayer.getAnimation() != -1 || client.getVarbitValue(VarbitID.BUSY) != 0,
			boatPoint == null ? WorldPointUtil.UNDEFINED : WorldPointUtil.fromLocalInstance(client, boatPoint),
			boatEntity == null ? WorldPointUtil.UNDEFINED
				: Math.floorMod((boatEntity.getTargetOrientation() + 64) / 128, 16));
	}

	@Subscribe
	public void onMenuEntryAdded(MenuEntryAdded event)
	{
		menuVerbs.onMenuEntryAdded(event);
	}

	@Subscribe
	public void onItemContainerChanged(ItemContainerChanged event)
	{
		int id = event.getContainerId();
		itemState.onContainerChanged(id, event.getItemContainer());
		if (id == InventoryID.BANK)
		{
			// The bank-open verdict is a widget read — client-thread only —
			// so it happens inside the invoke where the interface has
			// settled; the post-close event arrives with an emptied
			// container but a closed bank widget, which the service treats
			// as drain and ignores. Queued ahead of the panel refresh below
			// so the owned-filter union reads the updated snapshot.
			clientThread.invoke(() -> itemState.noteLastSeenBank(
				event.getItemContainer(),
				gameWidgets.isWidgetOpen(InterfaceID.Bankmain.UNIVERSE)));
		}
		if (panel != null && (id == InventoryID.BANK || id == InventoryID.INV || id == InventoryID.WORN))
		{
			panel.onItemContainersChanged();
		}
	}

	@Subscribe
	public void onVarbitChanged(VarbitChanged event)
	{
		// Rune pouch contents and the Lumbridge Elite diary feed the eligibility
		// snapshot but change without firing a container event.
		itemState.onVarbitChanged(event.getVarbitId());
		// The boat varbits feed the sailing snapshot and may declare a
		// route-invalidating change through the service.
		sailing.onVarbitChanged(event.getVarbitId());
		// The spellbook gates which teleport spells the route may cast.
		if (event.getVarbitId() == VarbitID.SPELLBOOK)
		{
			Player player = client.getLocalPlayer();
			coordinator.spellbookChanged(player == null ? WorldPointUtil.UNDEFINED
				: WorldPointUtil.fromLocalInstance(client, player));
		}
		// A respawn varbit turns on when the respawn moves to its point, including
		// at login, and off when it moves away or the player hops
		RespawnPoint respawn = respawnSignals.get(String.valueOf(event.getVarbitId()));
		if (respawn != null && event.getValue() == 0)
		{
			respawnClearedTick = client.getTickCount();
		}
		else if (respawn != null)
		{
			respawnSetTick = client.getTickCount();
			settings.write("respawnPoint", respawn);
		}
	}

	/**
	 * Prifddinas and Ferox Enclave have no respawn varbit, so their NPC's
	 * confirmation sets the respawn point. A switch from a varbit point to
	 * Lumbridge turns the varbit off on the tick of the NPC's confirmation; a
	 * hop also turns it off but shows no dialogue, and a switch between two
	 * varbit points turns another on in the same tick.
	 */
	@Subscribe
	public void onChatMessage(ChatMessage event)
	{
		if (event.getType() != ChatMessageType.DIALOG)
		{
			return;
		}
		int tick = client.getTickCount();
		RespawnPoint respawn = respawnSignals.get(event.getMessage());
		if (respawn != null)
		{
			settings.write("respawnPoint", respawn);
		}
		else if (respawnClearedTick == tick && respawnSetTick != tick)
		{
			settings.write("respawnPoint", RespawnPoint.LUMBRIDGE);
		}
	}

	@Subscribe
	public void onScriptPostFired(ScriptPostFired event)
	{
		if (event.getScriptId() != PohService.TELENEXUS_CREATE_TELELINE)
		{
			return;
		}
		Widget widget = client.getScriptActiveWidget();
		if (widget != null)
		{
			pohService.putFromDialogLine(widget.getText());
		}
	}

	@Subscribe
	public void onWidgetLoaded(WidgetLoaded event)
	{
		annotator.widgetLoaded(event.getGroupId());
		coordinator.widgetLoaded(event.getGroupId());

		if (event.getGroupId() == InterfaceID.TELENEXUS_TELEPORT)
		{
			pohService.dialogOpened();
		}
		if (event.getGroupId() == InterfaceID.TELENEXUS_TELEPORT
			|| event.getGroupId() == InterfaceID.TELENEXUS)
		{
			pohService.nexusDialogOpened(clientThread);
		}

		// Refresh the spirit tree cache on every menu open: the menu is
		// authoritative for the planted patches it lists, and other detection
		// sources (in-region varbits, persisted profile state) fill in the rest.
		switch (event.getGroupId())
		{
			case InterfaceID.MENU:
				clientThread.invokeLater(() -> spiritTrees.onMenuOpened(false));
				break;
			case InterfaceID.MENU_NEW:
				clientThread.invokeLater(() -> spiritTrees.onMenuOpened(true));
				break;
		}
	}

	@Subscribe
	public void onWidgetClosed(WidgetClosed event)
	{
		coordinator.widgetClosed(event.getGroupId());
	}

	@Subscribe
	public void onPostClientTick(PostClientTick event)
	{
		annotator.postClientTick(scheduler.getActiveSearch());
	}
}
