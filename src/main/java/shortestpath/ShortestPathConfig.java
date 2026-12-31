package shortestpath;

import java.awt.Color;
import net.runelite.client.config.*;
import shortestpath.settings.*;

@ConfigGroup(Settings.CONFIG_GROUP)
public interface ShortestPathConfig extends Config
{
	/** Ends the tooltip of every unlock the player has to declare by hand. */
	String NOT_DETECTED = "to the client,<br>so the plugin cannot detect it automatically.<br>" +
		"Enabling this declares the unlock without verification";

	@ConfigSection(
		name = "General",
		description = "General plugin options",
		position = 0
	)
	String general = "sectionGeneral";

	@ConfigItem(
		keyName = "showSidebarPanel",
		name = "Show Sidebar Panel",
		description = "Show the Shortest Path icon in the RuneLite sidebar",
		position = 1,
		section = general
	)
	default boolean showSidebarPanel()
	{
		return true;
	}

	@ConfigSection(
		name = "Routing",
		description = "Which routes and transports the pathfinder may use. More transport, teleport and unlock options live in the Shortest Path sidebar panel.",
		position = 100
	)
	String routing = "sectionRouting";

	@ConfigItem(
		keyName = "avoidWilderness",
		name = "Avoid Wilderness",
		description = "Whether the wilderness should be avoided if possible<br>" +
			"(otherwise, will e.g. use wilderness lever from Edgeville to Ardougne)",
		position = 101,
		section = routing
	)
	default boolean avoidWilderness()
	{
		return true;
	}

	@ConfigItem(
		keyName = "inventoryTeleportItems",
		name = "Inventory Items",
		description = "Which teleport items you carry or wear to use.<br>" +
			"Permanent skips consumables, such as tablets.",
		position = 102,
		section = routing
	)
	default TeleportItemFilter inventoryTeleportItems()
	{
		return TeleportItemFilter.PERMANENT;
	}

	@ConfigItem(
		keyName = "teleportItemCheck",
		name = "Item Check",
		description = "Carried: items you have.<br>" +
			"Unlocked: also items you lack but meet the requirements for.<br>" +
			"Everything: all items, without skill, quest or game unlock checks.<br>" +
			"Unlocked and Everything ignore Bank Items for teleport items.",
		position = 103,
		section = routing
	)
	default TeleportItemCheck teleportItemCheck()
	{
		return TeleportItemCheck.CARRIED;
	}

	@ConfigItem(
		keyName = "currencyThreshold",
		name = "Currency Threshold",
		description = "The maximum amount of currency to use on a single transportation method.<br>" +
			"The currencies affected by the threshold are coins, trading sticks, ecto-tokens and warrior guild tokens.",
		position = 104,
		section = routing
	)
	default int currencyThreshold()
	{
		return 100000;
	}

	@Range
	@ConfigItem(
		keyName = "boatRecoveryThreshold",
		name = "Boat Recovery Limit",
		description = "Maximum coins per boat recovery at a shipwright (0 disables recovery).<br>Recovery can discard cargo.",
		position = 105,
		section = routing
	)
	default int boatRecoveryThreshold()
	{
		return 0;
	}

	@ConfigSection(
		name = "Banking",
		description = "Routes that visit a bank to collect teleport items",
		position = 200
	)
	String banking = "sectionBanking";

	@ConfigItem(
		keyName = "bankTeleportItems",
		name = "Bank Items",
		description = "Which teleport items from your bank to use.<br>" +
			"No more than Inventory Items allows. Unless None, routes may visit a bank<br>" +
			"and use banked coins, runes and staves, while teleport items or tablets are on.",
		position = 201,
		section = banking
	)
	default TeleportItemFilter bankTeleportItems()
	{
		return TeleportItemFilter.NONE;
	}

	@ConfigItem(
		keyName = "preferredBank",
		name = "Preferred Bank",
		description = "The bank to use when a route banks.<br>" +
			"Another bank is only used when it saves more than the Other Bank Threshold",
		position = 202,
		section = banking
	)
	default PreferredBank preferredBank()
	{
		return PreferredBank.NONE;
	}

	@ConfigItem(
		keyName = "costOtherBanks",
		name = "Other Bank Threshold",
		description = "How many extra tiles a bank other than your preferred bank must save<br>" +
			"to be used instead (only applies once you prefer a bank)",
		position = 203,
		section = banking
	)
	@Range(max = 10000)
	default int costOtherBanks()
	{
		return 5;
	}

	@ConfigItem(
		keyName = "costBankVisit",
		name = "Bank Visit Threshold",
		description = "How many extra tiles fetching a teleport item from your bank must save<br>" +
			"to be preferred over options already at hand (0 treats banking as free)",
		position = 204,
		section = banking
	)
	@Range(max = 10000)
	default int costBankVisit()
	{
		return 0;
	}

	@ConfigSection(
		name = "Unlocks",
		description = "Unlocks the plugin cannot detect from the game, and your respawn point",
		position = 300
	)
	String unlocks = "sectionUnlocks";

	@ConfigItem(
		keyName = "unlockCanoeAxe",
		name = "Axe Stored At A Canoe Station",
		description = "Enable if you have stored an axe at a canoe station.<br>" +
			"The game does not expose the stored axe " + NOT_DETECTED,
		position = 301,
		section = unlocks
	)
	default boolean unlockCanoeAxe()
	{
		return false;
	}

	@ConfigItem(
		keyName = "unlockXericsHonour",
		name = "Xeric's Honour Unlocked",
		description = "Enable if you have used an ancient tablet on your Xeric's talisman.<br>" +
			"The game does not expose the tablet unlock " + NOT_DETECTED,
		position = 302,
		section = unlocks
	)
	default boolean unlockXericsHonour()
	{
		return false;
	}

	@ConfigItem(
		keyName = "unlockDragontoothPassage",
		name = "Dragontooth Island Free Passage",
		description = "Enable if you have permanently unlocked free boat passage to Dragontooth Island<br>" +
			"(the one-time Ghosts Ahoy reward paid to the ghost captain).<br>" +
			"The game does not expose the unlock " + NOT_DETECTED,
		position = 303,
		section = unlocks
	)
	default boolean unlockDragontoothPassage()
	{
		return false;
	}

	@ConfigItem(
		keyName = "respawnPoint",
		name = "Respawn Point",
		description = "Your respawn point. Updates when you change it in game",
		position = 304,
		section = unlocks
	)
	default RespawnPoint respawnPoint()
	{
		return RespawnPoint.LUMBRIDGE;
	}

	@ConfigSection(
		name = "Path Behaviour",
		description = "When the path is recalculated, finished or marked unreachable",
		position = 400
	)
	String pathBehaviour = "sectionPathBehaviour";

	@ConfigItem(
		keyName = "cancelInstead",
		name = "Cancel Instead Of Recalculating",
		description = "Whether the path should be cancelled rather than recalculated " +
			"when the recalculate distance limit is exceeded",
		position = 401,
		section = pathBehaviour
	)
	default boolean cancelInstead()
	{
		return false;
	}

	@ConfigItem(
		keyName = "recalculateDistance",
		name = "Recalculate Distance",
		description = "Distance from the path the player should be for it to be recalculated (-1 for never)",
		position = 402,
		section = pathBehaviour
	)
	@Range(min = -1, max = 20000)
	default int recalculateDistance()
	{
		return 10;
	}

	@ConfigItem(
		keyName = "finishDistance",
		name = "Finish Distance",
		description = "Distance from the target tile at which the path should be ended (-1 for never)",
		position = 403,
		section = pathBehaviour
	)
	@Range(min = -1, max = 50)
	default int reachedDistance()
	{
		return 5;
	}

	@ConfigItem(
		keyName = "unreachableTargetDistanceThreshold",
		name = "Unreachable Target Distance",
		description = "Distance from the target at which a finished path is considered not to reach the target.<br>" +
			"Useful for determining if a path is potentially invalid.",
		position = 404,
		section = pathBehaviour
	)
	@Range(max = 20000)
	default int unreachableTargetDistance()
	{
		return 2;
	}

	@ConfigItem(
		keyName = "collisionAwareBlockedTargets",
		name = "Collision-Aware Blocked Targets",
		description = "When the target tile cannot be stood on, limit the fallback goal tiles to tiles<br>" +
			"connected to it through the collision map (the same side of walls), instead of every<br>" +
			"walkable tile within the unreachable target distance",
		position = 405,
		section = pathBehaviour
	)
	default boolean collisionAwareBlockedTargets()
	{
		return true;
	}

	@ConfigItem(
		keyName = "showUnreachableText",
		name = "Show Unreachable Text",
		description = "Whether to display text on the player tile when the destination cannot be reached",
		position = 406,
		section = pathBehaviour
	)
	default boolean showUnreachableText()
	{
		return true;
	}

	@ConfigSection(
		name = "Display",
		description = "Path display on world map, minimap and scene tiles",
		position = 500
	)
	String display = "sectionDisplay";

	@ConfigItem(
		keyName = "drawMap",
		name = "Draw Path On World Map",
		description = "Draw the path on the world map",
		position = 501,
		section = display
	)
	default boolean drawMap()
	{
		return true;
	}

	@ConfigItem(
		keyName = "drawMinimap",
		name = "Draw Path On Minimap",
		description = "Draw the path on the minimap",
		position = 502,
		section = display
	)
	default boolean drawMinimap()
	{
		return true;
	}

	@ConfigItem(
		keyName = "drawTiles",
		name = "Draw Path On Tiles",
		description = "Draw the path on the game tiles",
		position = 503,
		section = display
	)
	default boolean drawTiles()
	{
		return true;
	}

	@ConfigItem(
		keyName = "pathStyle",
		name = "Path Style",
		description = "Draw the path as tiles, a segmented line, or a line with direction arrows",
		position = 504,
		section = display
	)
	default TileStyle pathStyle()
	{
		return TileStyle.TILES;
	}

	@ConfigItem(
		keyName = "showTeleportPulse",
		name = "Teleport Pulse",
		description = "Pulse the tile when the next teleport on the path is due",
		position = 505,
		section = display
	)
	default boolean showTeleportPulse()
	{
		return false;
	}

	@ConfigItem(
		keyName = "showTileCounter",
		name = "Show Tile Counter",
		description = "Whether to display the number of tiles travelled, number of tiles remaining or disable counting",
		position = 506,
		section = display
	)
	default TileCounter showTileCounter()
	{
		return TileCounter.DISABLED;
	}

	@ConfigItem(
		keyName = "tileCounterStep",
		name = "Tile Counter Step",
		description = "The number of tiles between the displayed tile counter numbers",
		position = 507,
		section = display
	)
	default int tileCounterStep()
	{
		return 1;
	}

	@ConfigSection(
		name = "On-screen Hints",
		description = "Hints and highlights for the next step of the path",
		position = 600
	)
	String hints = "sectionHints";

	@ConfigItem(
		keyName = "showTransportInfo",
		name = "Show Transport Info",
		description = "Whether to display transport destination hint info, e.g. which chat option and text to click",
		position = 601,
		section = hints
	)
	default boolean showTransportInfo()
	{
		return true;
	}

	@ConfigItem(
		keyName = "showBankPickupInfo",
		name = "Show Transport Hint At Pickup",
		description = "When standing at a bank on the path, also show the transport hint " +
			"for the next step requiring an item pickup",
		position = 602,
		section = hints
	)
	default boolean showBankPickupInfo()
	{
		return false;
	}

	@ConfigItem(
		keyName = "highlightSpellbookSpells",
		name = "Highlight Spellbook Spells",
		description = "Highlight spells in the spellbook that need to be cast for the current path step",
		position = 603,
		section = hints
	)
	default boolean highlightSpellbookSpells()
	{
		return true;
	}

	@ConfigItem(
		keyName = "highlightInventoryItems",
		name = "Highlight Inventory Items",
		description = "Highlight items in the inventory and equipment that need to be used for the current path step",
		position = 604,
		section = hints
	)
	default boolean highlightInventoryItems()
	{
		return true;
	}

	@ConfigItem(
		keyName = "highlightBankPickupItems",
		name = "Highlight Bank Pickup Items",
		description = "Highlight items in the bank that need to be picked up for the current path",
		position = 605,
		section = hints
	)
	default boolean highlightBankPickupItems()
	{
		return true;
	}

	@ConfigSection(
		name = "Colours",
		description = "Path colours on map, minimap and scene tiles",
		position = 700
	)
	String colours = "sectionColours";

	@Alpha
	@ConfigItem(
		keyName = "colourPath",
		name = "Path",
		description = "Path tile colour on map, minimap and scene",
		position = 701,
		section = colours
	)
	default Color colourPath()
	{
		return Color.RED;
	}

	@Alpha
	@ConfigItem(
		keyName = "colourPathCalculating",
		name = "Calculating",
		description = "Path tile colour while calculating," +
			"<br>and of unused targets with multiple targets",
		position = 702,
		section = colours
	)
	default Color colourPathCalculating()
	{
		return Color.BLUE;
	}

	@Alpha
	@ConfigItem(
		keyName = "colourPathUnreachable",
		name = "Unreachable",
		description = "Path tile colour when the target is still too far away",
		position = 703,
		section = colours
	)
	default Color colourPathUnreachable()
	{
		return new Color(200, 40, 240);
	}

	@Alpha
	@ConfigItem(
		keyName = "colourText",
		name = "Text",
		description = "Text colour for the tile counter and fairy ring codes",
		position = 704,
		section = colours
	)
	default Color colourText()
	{
		return Color.WHITE;
	}

	@ConfigItem(
		keyName = "colourTeleportPulse",
		name = "Teleport Pulse",
		description = "Pulsing teleport highlight colour",
		position = 705,
		section = colours
	)
	default Color colourTeleportPulse()
	{
		return new Color(255, 170, 0);
	}

	@Alpha
	@ConfigItem(
		keyName = "colourBankPickupHighlight",
		name = "Bank Pickup Highlight",
		description = "Highlight colour for bank items needed on the current path",
		position = 706,
		section = colours
	)
	default Color colourBankPickupHighlight()
	{
		return Color.CYAN;
	}

	@ConfigSection(
		name = "Hotkeys",
		description = "Keyboard shortcut options",
		position = 800
	)
	String hotkeys = "sectionHotkeys";

	@ConfigItem(
		keyName = "clearPathHotkey",
		name = "Clear Current Path",
		description = "Clear-path hotkey",
		position = 801,
		section = hotkeys
	)
	default Keybind clearPathHotkey()
	{
		return Keybind.NOT_SET;
	}

	@ConfigSection(
		name = "Advanced",
		description = "Pathfinder tuning. Most players should leave these alone.",
		position = 900,
		closedByDefault = true
	)
	String advanced = "sectionAdvanced";

	@ConfigItem(
		keyName = "calculationCutoff",
		name = "Calculation Cutoff",
		description = "The cutoff threshold in number of ticks (0.6 seconds) of no progress being<br>" +
			"made towards the path target before the calculation will be stopped",
		position = 901,
		section = advanced
	)
	@Range(min = 1, max = 30)
	default int calculationCutoff()
	{
		return 5;
	}

	@ConfigItem(
		keyName = "aStarHeuristicWeight",
		name = "A* Heuristic Weight",
		description = "Makes the A* backend search faster at the price of a suboptimal route.<br>" +
			"The route costs at most this percentage of the optimal route's cost:<br>" +
			"100 always finds the optimal route, 300 may find one up to 3x as costly.",
		position = 902,
		section = advanced
	)
	@Range(min = 100, max = 300)
	default int aStarHeuristicWeight()
	{
		return 100;
	}
}
