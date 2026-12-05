package shortestpath.debug;

import java.awt.Color;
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
		keyName = "drawTransports",
		name = "Draw Transports",
		description = "Draw all transports on map and game view.<br>White = available, Orange = unavailable (missing requirements)",
		position = 204
	)
	default boolean drawTransports()
	{
		return false;
	}

	@ConfigItem(
		keyName = "drawCollisionMap",
		name = "Draw Collision Map",
		description = "Draw the collision map",
		position = 205
	)
	default boolean drawCollisionMap()
	{
		return false;
	}

	@ConfigItem(
		keyName = "drawDebugPanel",
		name = "Show Debug Panel",
		description = "Show the pathfinding debug stats panel",
		position = 206
	)
	default boolean drawDebugPanel()
	{
		return false;
	}

	@ConfigItem(
		keyName = "drawClickPoints",
		name = "Show Click Points",
		description = "Highlight route click points in magenta in the game view",
		position = 208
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
}
