package shortestpath.debug;

import java.awt.Color;
import java.util.EnumSet;
import java.util.Set;
import net.runelite.client.config.Alpha;
import net.runelite.client.config.Config;
import net.runelite.client.config.ConfigGroup;
import net.runelite.client.config.ConfigItem;
import shortestpath.settings.Settings;

// Keep existing profile values and the postTransports API setting.
@ConfigGroup(Settings.CONFIG_GROUP)
public interface DebugConfig extends Config
{
	@ConfigItem(
		keyName = "debugLayers",
		name = "Debug layers",
		description = "The debug views to draw:<br>"
			+ "Stats panel: the pathfinding search state, timings and errors<br>"
			+ "Targets and goals: each target, coloured by how it resolved, and the goal tiles a blocked target "
			+ "finishes on instead<br>"
			+ "Teleport destinations: where each teleport usable from anywhere lands; white = usable, "
			+ "blue = usable after banking, orange = unavailable<br>"
			+ "Transports: a dot on each transport origin, white = available, orange = unavailable; "
			+ "hover one for its routes<br>"
			+ "Bank approach tiles: cyan = bank requirements met, orange = unavailable<br>"
			+ "Collision map: blocked tiles, walls (solid) and doors (dashed)<br>"
			+ "Click points: exact route click points in the game view<br>"
			+ "Location list (minimap): cyan markers for the sidebar’s current category and search results",
		position = 204
	)
	default Set<DebugLayer> debugLayers()
	{
		Set<DebugLayer> layers = EnumSet.noneOf(DebugLayer.class);
		if (drawDebugPanel())
		{
			layers.add(DebugLayer.PANEL);
		}
		if (drawTransports())
		{
			layers.add(DebugLayer.TRANSPORTS);
		}
		if (drawCollisionMap())
		{
			layers.add(DebugLayer.COLLISION_MAP);
		}
		if (drawClickPoints())
		{
			layers.add(DebugLayer.CLICK_POINTS);
		}
		return layers;
	}

	/**
	 * Legacy persisted settings used as the migration default for {@link #debugLayers()}.
	 * Remove once the old config values are no longer supported.
	 */
	@ConfigItem(
		keyName = "drawTransports",
		name = "",
		description = "",
		hidden = true
	)
	default boolean drawTransports()
	{
		return false;
	}

	@ConfigItem(
		keyName = "drawCollisionMap",
		name = "",
		description = "",
		hidden = true
	)
	default boolean drawCollisionMap()
	{
		return false;
	}

	@ConfigItem(
		keyName = "drawDebugPanel",
		name = "",
		description = "",
		hidden = true
	)
	default boolean drawDebugPanel()
	{
		return false;
	}

	@ConfigItem(
		keyName = "drawClickPoints",
		name = "",
		description = "",
		hidden = true
	)
	default boolean drawClickPoints()
	{
		return false;
	}

	@ConfigItem(
		keyName = "postTransports",
		name = "Post Transports",
		description = "Post the current path's transports as a PluginMessage event",
		position = 209
	)
	default boolean postTransports()
	{
		return false;
	}

	@Alpha
	@ConfigItem(
		keyName = "colourTransports",
		name = "Transports",
		description = "Transport tile colour",
		position = 210
	)
	default Color colourTransports()
	{
		return new Color(0, 255, 0, 128);
	}

	@Alpha
	@ConfigItem(
		keyName = "colourCollisionMap",
		name = "Collision Map",
		description = "Collision map tile colour",
		position = 211
	)
	default Color colourCollisionMap()
	{
		return new Color(0, 128, 255, 128);
	}

	// Legacy plugin-message overrides take precedence over the saved layer selection.
	static boolean draws(DebugLayer layer, Set<DebugLayer> layers, Settings settings)
	{
		String key;
		switch (layer)
		{
			case PANEL:
				key = "drawDebugPanel";
				break;
			case TRANSPORTS:
				key = "drawTransports";
				break;
			case COLLISION_MAP:
				key = "drawCollisionMap";
				break;
			case CLICK_POINTS:
				key = "drawClickPoints";
				break;
			default:
				return layers.contains(layer);
		}
		Object override = settings.getOverrides().get(key);
		return override instanceof Boolean ? (Boolean) override : layers.contains(layer);
	}
}
