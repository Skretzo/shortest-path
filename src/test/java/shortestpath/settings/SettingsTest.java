package shortestpath.settings;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.awt.Color;
import java.lang.invoke.MethodHandles;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.lang.reflect.Type;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

import org.junit.Test;

import net.runelite.client.config.ConfigItem;
import net.runelite.client.config.ConfigManager;
import shortestpath.settings.TeleportItemCheck;
import shortestpath.ShortestPathConfig;
import shortestpath.TestShortestPathConfig;
import shortestpath.TileCounter;
import shortestpath.TileStyle;
import shortestpath.poh.PohNexusPortal;
import shortestpath.transport.TransportType;

/** A key's value is its override (when it has the key's type), else its stored value, else its default. */
public class SettingsTest
{
	private final TestShortestPathConfig config = new TestShortestPathConfig();
	private final Settings settings = Settings.wrap(config);
	private final Map<String, Object> profile = new HashMap<>();

	@Test
	public void overrideWinsOverStoredWinsOverDefault()
	{
		assertEquals(100000, settings.num(ConfigKey.CURRENCY_THRESHOLD));
		config.set("currencyThreshold", 40);
		assertEquals(40, settings.num(ConfigKey.CURRENCY_THRESHOLD));
		settings.applyOverrides(Map.of("currencyThreshold", 70));
		assertEquals(70, settings.num(ConfigKey.CURRENCY_THRESHOLD));
		settings.clearOverrides();
		assertEquals(40, settings.num(ConfigKey.CURRENCY_THRESHOLD));
	}

	@Test
	public void overrideOfAnotherTypeIsIgnored()
	{
		settings.applyOverrides(Map.of("avoidWilderness", "no", "currencyThreshold", true, "colourPath", 7));
		assertTrue(settings.bool(ConfigKey.AVOID_WILDERNESS));
		assertEquals(100000, settings.num(ConfigKey.CURRENCY_THRESHOLD));
		assertEquals(new Color(255, 0, 0), settings.get(ConfigKey.COLOUR_PATH));
	}

	@Test
	public void enumOverridesUseTheDisplayName()
	{
		settings.applyOverrides(Map.of("pathStyle", "Arrow line", "showTileCounter", "REMAINING"));
		assertEquals(TileStyle.ARROW_LINE, settings.get(ConfigKey.PATH_STYLE));
		assertEquals(TileCounter.DISABLED, settings.get(ConfigKey.SHOW_TILE_COUNTER));
	}

	/**
	 * The old combined modes, which stored profiles and plugin messages may still name,
	 * with what each means: enum name, label, inventory filter, bank filter, item check.
	 */
	private static final Object[][] OLD_MODES = {
		{"NONE", "None", TeleportItemFilter.NONE, TeleportItemFilter.NONE, TeleportItemCheck.CARRIED},
		{"INVENTORY", "Inventory", TeleportItemFilter.ALL, TeleportItemFilter.NONE, TeleportItemCheck.CARRIED},
		{"INVENTORY_NON_CONSUMABLE", "Inventory (perm)", TeleportItemFilter.PERMANENT, TeleportItemFilter.NONE, TeleportItemCheck.CARRIED},
		{"INVENTORY_AND_BANK", "Inventory and Bank", TeleportItemFilter.ALL, TeleportItemFilter.ALL, TeleportItemCheck.CARRIED},
		{"INVENTORY_AND_BANK_NON_CONSUMABLE", "Inventory and Bank (perm)",
			TeleportItemFilter.PERMANENT, TeleportItemFilter.PERMANENT, TeleportItemCheck.CARRIED},
		{"INVENTORY_ALL_AND_BANK_NON_CONSUMABLE", "Inventory (all) and Bank (perm)",
			TeleportItemFilter.ALL, TeleportItemFilter.PERMANENT, TeleportItemCheck.CARRIED},
		{"UNLOCKED", "Unlocked", TeleportItemFilter.ALL, TeleportItemFilter.NONE, TeleportItemCheck.UNLOCKED},
		{"UNLOCKED_NON_CONSUMABLE", "Unlocked (perm)", TeleportItemFilter.PERMANENT, TeleportItemFilter.NONE, TeleportItemCheck.UNLOCKED},
		{"ALL", "All", TeleportItemFilter.ALL, TeleportItemFilter.NONE, TeleportItemCheck.EVERYTHING},
		{"ALL_NON_CONSUMABLE", "All (perm)", TeleportItemFilter.PERMANENT, TeleportItemFilter.NONE, TeleportItemCheck.EVERYTHING}};

	private void assertTeleportItemSettings(String message, Object inventory, Object bank, Object check)
	{
		assertEquals(message + " inventory", inventory, settings.get(ConfigKey.INVENTORY_TELEPORT_ITEMS));
		assertEquals(message + " bank", bank, settings.get(ConfigKey.BANK_TELEPORT_ITEMS));
		assertEquals(message + " check", check, settings.get(ConfigKey.TELEPORT_ITEM_CHECK));
	}

	@Test
	public void everyOldModeLabelSetsTheThreeSettingsAsAnOverride() throws Exception
	{
		assertEquals("every old mode needs a row here and in the docs",
			OLD_MODES.length, TeleportationItem.values().length);
		String docs = Files.readString(Paths.get("docs", "Cross-plugin-communication.md"));
		for (Object[] row : OLD_MODES)
		{
			String label = (String) row[1];
			assertEquals("label of " + row[0], label, TeleportationItem.valueOf((String) row[0]).toString());
			assertTrue(label + " is documented", docs.contains("`" + label + "`"));
			// The stored values differ from the row, so a label that fails to resolve cannot pass.
			config.setUseTeleportationItemsValue("NONE".equals(row[0]) ? TeleportationItem.ALL : TeleportationItem.NONE);
			settings.applyOverrides(Map.of("useTeleportationItems", label));
			assertTeleportItemSettings(label, row[2], row[3], row[4]);
		}
	}

	@Test
	public void teleportModeLabelsMatchTheirCaseExactly()
	{
		config.setUseTeleportationItemsValue(TeleportationItem.NONE);
		settings.applyOverrides(Map.of("useTeleportationItems", "Inventory (all) and bank (perm)"));
		assertTeleportItemSettings("a differently cased label is not a mode",
			TeleportItemFilter.NONE, TeleportItemFilter.NONE, TeleportItemCheck.CARRIED);
	}

	@Test
	public void aNewKeySentWithTheOldOneWins()
	{
		Map<String, Object> payload = Map.of("useTeleportationItems", "Inventory and Bank", "bankTeleportItems", "None");
		settings.applyOverrides(payload);
		assertTeleportItemSettings("mixed payload", TeleportItemFilter.ALL, TeleportItemFilter.NONE, TeleportItemCheck.CARRIED);
		assertEquals("the echo is the payload as sent", payload, settings.getOverrides());
	}

	@Test
	public void anInvalidNewKeyLeavesTheOldOneInForce()
	{
		config.setUseTeleportationItemsValue(TeleportationItem.NONE);
		// The display label is "None", so the constant name is not a value of the key
		settings.applyOverrides(Map.of("useTeleportationItems", "Inventory and Bank", "bankTeleportItems", "NONE"));
		assertTeleportItemSettings("invalid new key", TeleportItemFilter.ALL, TeleportItemFilter.ALL, TeleportItemCheck.CARRIED);
	}

	@Test
	public void clearingOverridesDropsTheExpandedSettings()
	{
		config.setUseTeleportationItemsValue(TeleportationItem.NONE);
		settings.applyOverrides(Map.of("useTeleportationItems", "All"));
		settings.clearOverrides();
		assertTeleportItemSettings("cleared", TeleportItemFilter.NONE, TeleportItemFilter.NONE, TeleportItemCheck.CARRIED);
	}

	/** Settings over a config manager whose profile is {@link #profile}. */
	private Settings profileSettings()
	{
		return new Settings(profileConfigManager(profile), new ShortestPathConfig()
		{
		});
	}

	/** A config manager that reads, writes and unsets the entries of {@code profile}. */
	public static ConfigManager profileConfigManager(Map<String, Object> profile)
	{
		ConfigManager configManager = mock(ConfigManager.class);
		when(configManager.getConfiguration(anyString(), anyString()))
			.thenAnswer(i -> (String) profile.get(i.<String>getArgument(1)));
		when(configManager.getConfiguration(anyString(), anyString(), any(Type.class)))
			.thenAnswer(i -> profile.get(i.<String>getArgument(1)));
		doAnswer(i -> profile.put(i.getArgument(1), i.getArgument(2)))
			.when(configManager).setConfiguration(anyString(), anyString(), (Object) any());
		doAnswer(i -> profile.remove(i.<String>getArgument(1)))
			.when(configManager).unsetConfiguration(anyString(), anyString());
		return configManager;
	}

	@Test
	public void everyChosenOldModeMovesToTheThreeSettings()
	{
		Settings stored = profileSettings();
		for (Object[] row : OLD_MODES)
		{
			if ("INVENTORY_NON_CONSUMABLE".equals(row[0]))
			{
				continue;
			}
			profile.put("useTeleportationItems", row[0]);
			profile.put("includeBankPath", "true");
			// RuneLite stores the defaults of the new keys before the plugin starts.
			profile.put("inventoryTeleportItems", TeleportItemFilter.ALL);
			profile.put("bankTeleportItems", TeleportItemFilter.ALL);
			profile.put("teleportItemCheck", TeleportItemCheck.CARRIED);

			stored.loadFromProfile();

			assertEquals("the whole profile after moving " + row[0],
				Map.of("inventoryTeleportItems", row[2], "bankTeleportItems", row[3], "teleportItemCheck", row[4]),
				profile);
		}
	}

	@Test
	public void theStoredZeroBankVisitThresholdBecomesTheStoredDefaultForModesWithoutBankItems()
	{
		// Stored, not removed: RuneLite's settings page shows a missing number as 0
		Settings stored = profileSettings();
		for (Object[] row : OLD_MODES)
		{
			profile.put("useTeleportationItems", row[0]);
			profile.put("costBankVisit", "0");

			stored.loadFromProfile();

			assertEquals((String) row[0], row[3] == TeleportItemFilter.NONE ? (Object) 10 : "0",
				profile.get("costBankVisit"));
		}

		profile.put("useTeleportationItems", "INVENTORY_NON_CONSUMABLE");
		profile.put("costBankVisit", "25");
		stored.loadFromProfile();
		assertEquals("a chosen threshold stays", "25", profile.get("costBankVisit"));

		profile.put("costBankVisit", "0");
		stored.loadFromProfile();
		assertEquals("a 0 set after the conversion stays", "0", profile.get("costBankVisit"));
	}

	@Test
	public void theStoredOldDefaultIsDroppedSoTheNewDefaultsApply()
	{
		// RuneLite stored the old default for players who never chose a mode
		profile.put("useTeleportationItems", "INVENTORY_NON_CONSUMABLE");
		Settings stored = profileSettings();

		stored.loadFromProfile();

		assertEquals(Map.of(), profile);
		assertEquals(TeleportItemFilter.ALL, stored.get(ConfigKey.INVENTORY_TELEPORT_ITEMS));
		assertEquals(TeleportItemFilter.ALL, stored.get(ConfigKey.BANK_TELEPORT_ITEMS));
	}

	@Test
	public void aLaterLoadKeepsWhatThePlayerChangedSince()
	{
		Settings stored = profileSettings();
		profile.put("useTeleportationItems", "INVENTORY");
		stored.loadFromProfile();
		profile.put("bankTeleportItems", TeleportItemFilter.ALL);

		stored.loadFromProfile();

		assertEquals(TeleportItemFilter.ALL, profile.get("bankTeleportItems"));
	}

	@Test
	public void aProfileWithoutAnOldValueIsLeftAlone()
	{
		profileSettings().loadFromProfile();

		assertEquals(Map.of(), profile);
	}

	@Test
	public void anUnknownOldValueIsRemovedAndChangesNothing()
	{
		profile.put("useTeleportationItems", "EVERYTHING");
		profile.put("bankTeleportItems", TeleportItemFilter.ALL);

		profileSettings().loadFromProfile();

		assertEquals(Map.of("bankTeleportItems", TeleportItemFilter.ALL), profile);
	}

	@Test
	public void aSettingReadBeforeTheMoveReturnsTheMovedValueAfterIt()
	{
		Settings stored = profileSettings();
		profile.put("useTeleportationItems", "INVENTORY");
		assertEquals(TeleportItemFilter.ALL, stored.get(ConfigKey.BANK_TELEPORT_ITEMS));

		stored.loadFromProfile();

		assertEquals(TeleportItemFilter.NONE, stored.get(ConfigKey.BANK_TELEPORT_ITEMS));
	}

	@Test
	public void overridesAreKeptVerbatimForTheEcho()
	{
		Map<String, Object> payload = Map.of("notAKey", 1, "useBoats", false);
		settings.applyOverrides(payload);
		assertEquals(payload, settings.getOverrides());
		settings.applyOverrides(Map.of());
		assertEquals("an empty payload keeps the overrides", payload, settings.getOverrides());
	}

	@Test
	public void configuredIgnoresOverrides()
	{
		settings.applyOverrides(Map.of("avoidWilderness", false));
		assertFalse(settings.bool(ConfigKey.AVOID_WILDERNESS));
		assertEquals(true, settings.configured("avoidWilderness"));
	}

	@Test(expected = IllegalArgumentException.class)
	public void configuredRejectsUnknownKeys()
	{
		settings.configured("notAKey");
	}

	@Test
	public void flagSetDefaultFollowsTheFlagUntilTheSetIsWritten()
	{
		config.set("useTeleportationPortalsPoh", true);
		assertEquals(EnumSet.allOf(PohNexusPortal.class), settings.get(ConfigKey.POH_NEXUS_PORTALS));
		settings.applyOverrides(Map.of("useTeleportationPortalsPoh", false));
		assertEquals(Set.of(), settings.get(ConfigKey.POH_NEXUS_PORTALS));
		assertEquals("the panel shows the configured flag",
			EnumSet.allOf(PohNexusPortal.class), settings.configured("pohNexusPortals"));
		config.setPohNexusPortalsValue(Set.of(PohNexusPortal.VARROCK));
		assertEquals(Set.of(PohNexusPortal.VARROCK), settings.get(ConfigKey.POH_NEXUS_PORTALS));
	}

	@Test
	public void transportTypeKeysHaveRows()
	{
		for (TransportType type : TransportType.values())
		{
			for (String key : new String[]{type.getEnabledKey(), type.getCostKey(), type.differentialCostKey()})
			{
				if (key != null)
				{
					assertNotNull(type + " names " + key, ConfigKey.forKey(key));
				}
			}
		}
	}

	/** Display keys appear in RuneLite's config panel too, so their default is declared twice. */
	@Test
	public void defaultsMatchTheConfigItemDefaults() throws Throwable
	{
		ShortestPathConfig defaults = (ShortestPathConfig) Proxy.newProxyInstance(
			ShortestPathConfig.class.getClassLoader(), new Class<?>[]{ShortestPathConfig.class},
			(proxy, method, args) -> MethodHandles.privateLookupIn(ShortestPathConfig.class, MethodHandles.lookup())
				.unreflectSpecial(method, ShortestPathConfig.class).bindTo(proxy).invokeWithArguments(args));
		Settings unwritten = Settings.wrap(defaults);
		for (Method method : ShortestPathConfig.class.getMethods())
		{
			ConfigItem item = method.getAnnotation(ConfigItem.class);
			if (item == null || method.getParameterCount() != 0 || !method.isDefault()
				|| ConfigKey.forKey(item.keyName()) == null)
			{
				continue;
			}
			assertEquals(item.keyName(), method.invoke(defaults), unwritten.configured(item.keyName()));
		}
	}
}
