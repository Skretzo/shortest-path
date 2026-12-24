package shortestpath;

import java.awt.Color;
import net.runelite.client.config.*;
import shortestpath.settings.PreferredBank;
import shortestpath.settings.RespawnPoint;
import shortestpath.settings.TeleportItemCheck;
import shortestpath.settings.TeleportItemFilter;

@ConfigGroup(ShortestPathPlugin.CONFIG_GROUP)
public interface ShortestPathConfig extends Config
{
	@ConfigSection(
		name = "General",
		description = "General plugin options",
		position = 0
	)
	String sectionGeneral = "sectionGeneral";

	@ConfigItem(
		keyName = "showSidebarPanel",
		name = "Show Sidebar Panel",
		description = "Show the Shortest Path icon in the RuneLite sidebar",
		position = 1,
		section = sectionGeneral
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
	String sectionRouting = "sectionRouting";

	@ConfigItem(
		keyName = "avoidWilderness",
		name = "Avoid Wilderness",
		description = "Whether the wilderness should be avoided if possible<br>" +
			"(otherwise, will e.g. use wilderness lever from Edgeville to Ardougne)",
		position = 101,
		section = sectionRouting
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
		section = sectionRouting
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
		section = sectionRouting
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
		section = sectionRouting
	)
	default int currencyThreshold()
	{
		return 100000;
	}

	@Range(min = 0)
	@ConfigItem(
		keyName = "boatRecoveryThreshold",
		name = "Boat Recovery Limit",
		description = "Maximum coins per boat recovery at a shipwright (0 disables recovery).<br>Recovery can discard cargo.",
		position = 105,
		section = sectionRouting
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
	String sectionBanking = "sectionBanking";

	@ConfigItem(
		keyName = "bankTeleportItems",
		name = "Bank Items",
		description = "Which teleport items from your bank to use.<br>" +
			"No more than Inventory Items allows. Unless None, routes may visit a bank<br>" +
			"and use banked coins, runes and staves, while teleport items or tablets are on.",
		position = 201,
		section = sectionBanking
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
		section = sectionBanking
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
		section = sectionBanking
	)
	@Range(min = 0, max = 10000)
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
		section = sectionBanking
	)
	@Range(min = 0, max = 10000)
	default int costBankVisit()
	{
		return 0;
	}

	@ConfigSection(
		name = "Unlocks",
		description = "Unlocks the plugin cannot detect from the game, and your respawn point",
		position = 300
	)
	String sectionUnlocks = "sectionUnlocks";

	@ConfigItem(
		keyName = "unlockCanoeAxe",
		name = "Axe Stored At A Canoe Station",
		description = "Enable if you have stored an axe at a canoe station.<br>" +
			"The game does not expose the stored axe to the client,<br>" +
			"so the plugin cannot detect it automatically.<br>" +
			"Enabling this declares the unlock without verification",
		position = 301,
		section = sectionUnlocks
	)
	default boolean unlockCanoeAxe()
	{
		return false;
	}

	@ConfigItem(
		keyName = "unlockXericsHonour",
		name = "Xeric's Honour Unlocked",
		description = "Enable if you have used an ancient tablet on your Xeric's talisman.<br>" +
			"The game does not expose the tablet unlock to the client,<br>" +
			"so the plugin cannot detect it automatically.<br>" +
			"Enabling this declares the unlock without verification",
		position = 302,
		section = sectionUnlocks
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
			"The game does not expose the unlock to the client,<br>" +
			"so the plugin cannot detect it automatically.<br>" +
			"Enabling this declares the unlock without verification",
		position = 303,
		section = sectionUnlocks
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
		section = sectionUnlocks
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
	String sectionPathBehaviour = "sectionPathBehaviour";

	@ConfigItem(
		keyName = "cancelInstead",
		name = "Cancel Instead Of Recalculating",
		description = "Whether the path should be cancelled rather than recalculated " +
			"when the recalculate distance limit is exceeded",
		position = 401,
		section = sectionPathBehaviour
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
		section = sectionPathBehaviour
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
		section = sectionPathBehaviour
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
		section = sectionPathBehaviour
	)
	@Range(min = 0, max = 20000)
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
		section = sectionPathBehaviour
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
		section = sectionPathBehaviour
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
	String sectionDisplay = "sectionDisplay";

	@ConfigItem(
		keyName = "drawMap",
		name = "Draw Path On World Map",
		description = "Draw the path on the world map",
		position = 501,
		section = sectionDisplay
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
		section = sectionDisplay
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
		section = sectionDisplay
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
		section = sectionDisplay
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
		section = sectionDisplay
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
		section = sectionDisplay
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
		section = sectionDisplay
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
	String sectionHints = "sectionHints";

	@ConfigItem(
		keyName = "showTransportInfo",
		name = "Show Transport Info",
		description = "Whether to display transport destination hint info, e.g. which chat option and text to click",
		position = 601,
		section = sectionHints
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
		section = sectionHints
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
		section = sectionHints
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
		section = sectionHints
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
		section = sectionHints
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
	String sectionColours = "sectionColours";

	@Alpha
	@ConfigItem(
		keyName = "colourPath",
		name = "Path",
		description = "Path tile colour on map, minimap and scene",
		position = 701,
		section = sectionColours
	)
	default Color colourPath()
	{
		return new Color(255, 0, 0);
	}

	@Alpha
	@ConfigItem(
		keyName = "colourPathCalculating",
		name = "Calculating",
		description = "Path tile colour while calculating," +
			"<br>and of unused targets with multiple targets",
		position = 702,
		section = sectionColours
	)
	default Color colourPathCalculating()
	{
		return new Color(0, 0, 255);
	}

	@Alpha
	@ConfigItem(
		keyName = "colourPathUnreachable",
		name = "Unreachable",
		description = "Path tile colour when the target is still too far away",
		position = 703,
		section = sectionColours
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
		section = sectionColours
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
		section = sectionColours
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
		section = sectionColours
	)
	default Color colourBankPickupHighlight()
	{
		return new Color(0, 255, 255, 255);
	}

	@ConfigSection(
		name = "Hotkeys",
		description = "Keyboard shortcut options",
		position = 800
	)
	String sectionHotkeys = "sectionHotkeys";

	@ConfigItem(
		keyName = "clearPathHotkey",
		name = "Clear Current Path",
		description = "Clear-path hotkey",
		position = 801,
		section = sectionHotkeys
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
	String sectionAdvanced = "sectionAdvanced";

	@ConfigItem(
		keyName = "calculationCutoff",
		name = "Calculation Cutoff",
		description = "The cutoff threshold in number of ticks (0.6 seconds) of no progress being<br>" +
			"made towards the path target before the calculation will be stopped",
		position = 901,
		section = sectionAdvanced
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
		section = sectionAdvanced
	)
	@Range(min = 100, max = 300)
	default int aStarHeuristicWeight()
	{
		return 100;
	}
}
