package shortestpath.poh;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import net.runelite.client.config.ConfigManager;
import org.junit.Before;
import org.junit.Test;

import shortestpath.scheduler.RefreshCoordinator;

public class PortalNexusKeybindTest
{
	private PohService keybinds;
	private RefreshCoordinator coordinator;

	@Before
	public void setUp()
	{
		coordinator = mock(RefreshCoordinator.class);
		keybinds = PohTestServices.forTesting(coordinator);
	}

	@Test
	public void testNexusMenuLabelFormat()
	{
		keybinds.putFromDialogLine("<col=ffffff>1 : Harmony Island");
		keybinds.putFromDialogLine("<col=ffffff>Y : Lassar (Ice Mountain)");

		assertEquals("1: Harmony Island Portal", keybinds.apply("Harmony Island Portal"));
		assertEquals("Y: Lassar Portal", keybinds.apply("Lassar Portal"));
	}

	@Test
	public void testParentheticalLocationMatchesSpellName()
	{
		keybinds.putFromDialogLine("<col=ffffff>K : Frozen Waste Plateau (Ghorrock)");
		keybinds.putFromDialogLine("<col=ffffff>A : Canifis (Kharyrll)");
		keybinds.putFromDialogLine("<col=ffffff>B : Demonic Ruins (Annakarl)");
		keybinds.putFromDialogLine("<col=ffffff>C : Graveyard of Shadows (Carrallanger)");
		keybinds.putFromDialogLine("<col=ffffff>D : Edgeville Dungeon (Paddewwa)");

		assertEquals("K: Ghorrock Portal", keybinds.apply("Ghorrock Portal"));
		assertEquals("A: Kharyrll Portal", keybinds.apply("Kharyrll Portal"));
		assertEquals("B: Annakarl Portal", keybinds.apply("Annakarl Portal"));
		assertEquals("C: Carrallanger Portal", keybinds.apply("Carrallanger Portal"));
		assertEquals("D: Paddewwa Portal", keybinds.apply("Paddewwa Portal"));
	}

	@Test
	public void testLiveDialogOrderOverridesDefault()
	{
		keybinds.putFromDialogLine("<col=735a28>Y:</col> Lassar");
		keybinds.putFromDialogLine("<col=735a28>S:</col> Catherby");

		assertEquals("Y: Lassar Portal", keybinds.apply("Lassar Portal"));
		assertEquals("S: Catherby Portal", keybinds.apply("Catherby Portal"));
	}

	@Test
	public void testApplyLeavesNameUnprefixedUntilDialogIsRead()
	{
		assertEquals("Lassar Portal", keybinds.apply("Lassar Portal"));
	}

	@Test
	public void testApplyReplacesStaleKeyPrefix()
	{
		keybinds.putFromDialogLine("Y: Lassar");

		assertEquals("Y: Lassar Portal", keybinds.apply("S: Lassar Portal"));
	}

	@Test
	public void testDiaryVariantDoesNotInheritObservedKey()
	{
		// "Grand Exchange" is a separate menu line with its own key; copying
		// Varrock's key to it would show a hint the game did not bind.
		keybinds.putFromDialogLine("4: Varrock");

		assertEquals("4: Varrock Portal", keybinds.apply("Varrock Portal"));
		assertEquals("Grand Exchange Portal", keybinds.apply("Grand Exchange Portal"));
	}

	@Test
	public void testDiaryVariantParsesOwnKey()
	{
		keybinds.putFromDialogLine("4: Varrock");
		keybinds.putFromDialogLine("5: Grand Exchange");

		assertEquals("4: Varrock Portal", keybinds.apply("Varrock Portal"));
		assertEquals("5: Grand Exchange Portal", keybinds.apply("Grand Exchange Portal"));
	}

	@Test
	public void testRespawnVariantsShareAKey()
	{
		keybinds.putFromDialogLine("7: Respawn point");

		assertEquals("7: Respawn Portal: Lumbridge", keybinds.apply("Respawn Portal: Lumbridge"));
		assertEquals("7: Respawn Portal: Falador", keybinds.apply("Respawn Portal: Falador"));
	}

	@Test
	public void testTruncatedFenkenstrainName()
	{
		keybinds.putFromDialogLine("<col=ffffff>8 : Fenken' Castle");

		assertEquals("8: Fenkenstrain's Castle Portal", keybinds.apply("Fenkenstrain's Castle Portal"));
	}

	@Test
	public void testOverflowDestinationHasNoKey()
	{
		keybinds.putFromDialogLine("Z: Catherby");

		assertEquals("Weiss Portal", keybinds.apply("Weiss Portal"));
	}

	@Test
	public void testNormalizeAliases()
	{
		assertEquals("ardougne", PohService.normalize("East Ardougne"));
		assertEquals("kourend", PohService.normalize("Kourend Castle"));
		assertEquals("lassar", PohService.normalize("Lassar Portal"));
		assertEquals("lassar", PohService.normalize("Lassar (Ice Mountain)"));
		assertEquals("ghorrock", PohService.normalize("Frozen Waste Plateau"));
		assertEquals("kharyrll", PohService.normalize("Canifis"));
		assertEquals("fenkenstrain s castle", PohService.normalize("Fenken' Castle"));
		assertEquals("fenkenstrain s castle", PohService.normalize("Fenkenstrain's Castle Portal"));
	}

	@Test
	public void testApplyNull()
	{
		assertNull(keybinds.apply(null));
	}

	@Test
	public void testSerializeRoundTrip()
	{
		Map<String, String> keys = new HashMap<>();
		PohService.deserialize("2|ghorrock=K|harmony island=1|lassar=Y|waterbirth island=F3", keys);

		assertEquals("K", keys.get("ghorrock"));
		assertEquals("1", keys.get("harmony island"));
		assertEquals("Y", keys.get("lassar"));
		assertEquals("F3", keys.get("waterbirth island"));
		assertEquals("2|ghorrock=K|harmony island=1|lassar=Y|waterbirth island=F3",
			PohService.serialize(keys));
	}

	@Test
	public void testDeserializeRejectsInvalidKeys()
	{
		Map<String, String> keys = new HashMap<>();
		PohService.deserialize("2|a=F13|b=F0|c=0|d=AB|e=Z|f=f5", keys);

		assertEquals(Map.of("e", "Z", "f", "F5"), keys);
	}

	@Test
	public void testDeserializeAdmitsFunctionKeys()
	{
		Map<String, String> keys = new HashMap<>();
		PohService.deserialize("2|a=F1|b=F10|c=F11|d=F12", keys);

		assertEquals(Map.of("a", "F1", "b", "F10", "c", "F11", "d", "F12"), keys);
	}

	@Test
	public void testLoadFromProfileAppliesSavedKeys()
	{
		ConfigManager configManager = mock(ConfigManager.class);
		when(configManager.getRSProfileConfiguration(
			"shortestpath", PohService.CONFIG_KEY))
			.thenReturn("2|lassar=Y|waterbirth island=F3");

		PohService persisted = new PohService(configManager, coordinator, null);
		persisted.loadFromProfile();

		// A consulted store always declares — the load is not conditional
		// on what it found.
		verify(coordinator).pohChanged(argThat(c -> "profile".equals(c.getKey())));
		assertEquals("Y: Lassar Portal", persisted.apply("Lassar Portal"));
		assertEquals("F3: Waterbirth Island Portal", persisted.apply("Waterbirth Island Portal"));
	}

	@Test
	public void testLoadFromProfileClearsPreviousAccount()
	{
		ConfigManager configManager = mock(ConfigManager.class);
		when(configManager.getRSProfileConfiguration(
			"shortestpath", PohService.CONFIG_KEY))
			.thenReturn("2|lassar=Y")
			.thenReturn(null);

		PohService persisted = new PohService(configManager);
		persisted.loadFromProfile();
		assertEquals("Y: Lassar Portal", persisted.apply("Lassar Portal"));

		persisted.loadFromProfile();
		assertEquals("Lassar Portal", persisted.apply("Lassar Portal"));
	}

	@Test
	public void testPersistIfDirtyWritesRsProfile()
	{
		ConfigManager configManager = mock(ConfigManager.class);
		PohService persisted = new PohService(configManager);
		persisted.putFromDialogLine("Y: Lassar");
		persisted.persistIfDirty();

		verify(configManager).setRSProfileConfiguration(
			eq("shortestpath"),
			eq(PohService.CONFIG_KEY),
			contains("lassar=Y"));
	}

	@Test
	public void testKeyedConfigurationSlotsKeepExplicitKeys()
	{
		keybinds.replaceIfPresent(PohService.parseSlotLabels(
			Arrays.asList("3: Varrock", "5: Lumbridge")));

		assertEquals("3: Varrock Portal", keybinds.apply("Varrock Portal"));
		assertEquals("5: Lumbridge Portal", keybinds.apply("Lumbridge Portal"));
	}

	@Test
	public void testUnkeyedConfigurationSlotsProduceNoKeys()
	{
		// Slot list position is not a keybind; unkeyed labels must not
		// manufacture one.
		keybinds.replaceIfPresent(PohService.parseSlotLabels(
			Arrays.asList("Harmony Island", "Lumbridge")));

		assertEquals("Harmony Island Portal", keybinds.apply("Harmony Island Portal"));
		assertEquals("Lumbridge Portal", keybinds.apply("Lumbridge Portal"));
	}

	@Test
	public void testUnkeyedConfigurationSlotsProduceNoFKeys()
	{
		String[] names = new String[38];
		Arrays.fill(names, "Lumbridge");
		names[35] = "Lunar Isle";
		names[36] = "Ourania";
		names[37] = "Waterbirth Island";

		keybinds.replaceIfPresent(PohService.parseSlotLabels(Arrays.asList(names)));

		assertEquals("Lunar Isle Portal", keybinds.apply("Lunar Isle Portal"));
		assertEquals("Ourania Portal", keybinds.apply("Ourania Portal"));
		assertEquals("Waterbirth Island Portal", keybinds.apply("Waterbirth Island Portal"));
	}

	@Test
	public void testPartialDialogDoesNotWipeCachedKeys()
	{
		keybinds.putFromDialogLine("1: Harmony Island");
		keybinds.putFromDialogLine("Y: Lassar");

		Map<String, String> partial = new HashMap<>();
		partial.put("harmony island", "1");
		keybinds.replaceIfPresent(partial);

		assertEquals("1: Harmony Island Portal", keybinds.apply("Harmony Island Portal"));
		assertEquals("Y: Lassar Portal", keybinds.apply("Lassar Portal"));
	}

	@Test
	public void testPartialDialogDoesNotPersistAShrink()
	{
		ConfigManager configManager = mock(ConfigManager.class);
		PohService persisted = new PohService(configManager);
		persisted.putFromDialogLine("1: Harmony Island");
		persisted.putFromDialogLine("Y: Lassar");
		persisted.persistIfDirty();
		clearInvocations(configManager);

		Map<String, String> partial = new HashMap<>();
		partial.put("harmony island", "1");
		persisted.replaceIfPresent(partial);

		verifyNoMoreInteractions(configManager);
		assertEquals("Y: Lassar Portal", persisted.apply("Lassar Portal"));
	}

	@Test
	public void testKeyedLineParsesFunctionKeys()
	{
		keybinds.putFromDialogLine("F3: Waterbirth Island");

		assertEquals("F3: Waterbirth Island Portal", keybinds.apply("Waterbirth Island Portal"));
	}

	@Test
	public void testUnkeyedDialogLineProducesNoKey()
	{
		// Lines whose hint is drawn as a sprite have no readable prefix and no
		// key can be assigned to them from their position.
		for (int i = 0; i < 37; i++)
		{
			keybinds.putFromDialogLine(i + ": destination " + i);
		}
		keybinds.putFromDialogLine(":  Waterbirth Island");

		assertEquals("Waterbirth Island Portal", keybinds.apply("Waterbirth Island Portal"));
	}

	@Test
	public void testBareDialogLineProducesNoKey()
	{
		// A plugin rewriting the menu can strip the key prefix entirely; a
		// bare destination name must not be assigned a positional key — and
		// declares nothing to the coordinator.
		keybinds.putFromDialogLine("<col=ffffff>Harmony Island");
		keybinds.putFromDialogLine("Lassar");
		keybinds.putFromDialogLine(":  Waterbirth Island");

		verify(coordinator, never()).pohChanged(any());
		assertEquals("Harmony Island Portal", keybinds.apply("Harmony Island Portal"));
		assertEquals("Lassar Portal", keybinds.apply("Lassar Portal"));
	}

	@Test
	public void testCompositeKeyPrefixIsShownAsRendered()
	{
		// Plugins such as Better Teleport Menu render user-defined binds with
		// RuneLite's Keybind text: modifiers, and spaces between keys of a sequence.
		keybinds.putFromDialogLine("<col=ffffff>Ctrl+G</col> : Varrock");
		keybinds.putFromDialogLine("Shift+F3: Waterbirth Island");
		keybinds.putFromDialogLine("<col=ffffff>Shift+A B</col> : Canifis (Kharyrll)");
		keybinds.putFromDialogLine("NumPad-4 : Lumbridge");

		assertEquals("Ctrl+G: Varrock Portal", keybinds.apply("Varrock Portal"));
		assertEquals("Shift+F3: Waterbirth Island Portal", keybinds.apply("Waterbirth Island Portal"));
		assertEquals("Shift+A B: Kharyrll Portal", keybinds.apply("Kharyrll Portal"));
		assertEquals("NumPad-4: Lumbridge Portal", keybinds.apply("Lumbridge Portal"));
	}

	@Test
	public void testDeserializeAdmitsCompositeKeys()
	{
		Map<String, String> keys = new HashMap<>();
		PohService.deserialize("2|a=Shift+C|b=Ctrl+Alt+F3|c=Shift+a b|d=Hyper+C|e=Shift+", keys);

		assertEquals(Map.of("a", "Shift+C", "b", "Ctrl+Alt+F3", "c", "Shift+A B"), keys);
	}

	@Test
	public void testConfigurationSlotsKeepReboundKeys()
	{
		// The teleport menu showed a rebound key for Kharyrll, Lunar Isle shows
		// none, and Barrows kept the game's key.
		keybinds.gameLine("<col=ffffff>A</col> : Canifis (Kharyrll)");
		keybinds.putFromDialogLine("<col=ffffff>Shift+C</col> : Canifis (Kharyrll)");
		keybinds.gameLine("<col=ffffff>E</col> : Lunar Isle");
		keybinds.putFromDialogLine("Lunar Isle");
		keybinds.gameLine("<col=ffffff>B</col> : Barrows");
		keybinds.putFromDialogLine("<col=ffffff>B</col> : Barrows");

		// The configuration interface lists the game's keys, after Barrows moved slot.
		keybinds.replaceFromConfigurationSlots(Arrays.asList(
			"A : Canifis (Kharyrll)", "D : Barrows", "E : Lunar Isle"));

		assertEquals("Shift+C: Kharyrll Portal", keybinds.apply("Kharyrll Portal"));
		assertEquals("Lunar Isle Portal", keybinds.apply("Lunar Isle Portal"));
		assertEquals("D: Barrows Portal", keybinds.apply("Barrows Portal"));
	}

	@Test
	public void testRestoringTheGameKeyEndsRebinding()
	{
		keybinds.gameLine("A : Kharyrll");
		keybinds.putFromDialogLine("Shift+C : Kharyrll");
		keybinds.dialogOpened();
		keybinds.gameLine("A : Kharyrll");
		keybinds.putFromDialogLine("A : Kharyrll");

		keybinds.replaceFromConfigurationSlots(Arrays.asList("G : Kharyrll"));

		assertEquals("G: Kharyrll Portal", keybinds.apply("Kharyrll Portal"));
	}

	@Test
	public void testReboundDestinationsPersist()
	{
		ConfigManager configManager = mock(ConfigManager.class);
		PohService persisted = new PohService(configManager);
		persisted.gameLine("A : Canifis (Kharyrll)");
		persisted.putFromDialogLine("Shift+C : Canifis (Kharyrll)");
		persisted.persistIfDirty();

		verify(configManager).setRSProfileConfiguration(
			eq("shortestpath"),
			eq(PohService.REBOUND_CONFIG_KEY),
			eq("2|kharyrll"));
		assertEquals(Set.of("kharyrll", "lassar"), PohService.deserializeNames("2|kharyrll|lassar"));
		assertEquals(Set.of(), PohService.deserializeNames("1|kharyrll"));
	}

	@Test
	public void testLoadFromProfileRestoresReboundAndJewelleryBoxKeys()
	{
		ConfigManager configManager = mock(ConfigManager.class);
		when(configManager.getRSProfileConfiguration("shortestpath", PohService.CONFIG_KEY))
			.thenReturn("2|kharyrll=Shift+C");
		when(configManager.getRSProfileConfiguration("shortestpath", PohService.REBOUND_CONFIG_KEY))
			.thenReturn("2|kharyrll");
		when(configManager.getRSProfileConfiguration("shortestpath", PohService.JEWELLERY_BOX_CONFIG_KEY))
			.thenReturn("2|3=|J=Shift+F");

		PohService persisted = new PohService(configManager);
		persisted.loadFromProfile();
		persisted.replaceFromConfigurationSlots(Arrays.asList("A : Kharyrll", "B : Barrows"));

		assertEquals("Shift+C: Kharyrll Portal", persisted.apply("Kharyrll Portal"));
		assertEquals("Shift+F: Farming Guild", persisted.applyJewelleryBox("J: Farming Guild"));
		assertEquals("Ferox Enclave", persisted.applyJewelleryBox("3: Ferox Enclave"));
	}

	@Test
	public void testJewelleryBoxShowsTheKeyOnItsLine()
	{
		keybinds.gameLine("<col=735a28>6</col>: Barbarian Outpost");
		keybinds.putJewelleryBoxLine("<col=735a28>O</col>: Barbarian Outpost");
		keybinds.gameLine("<col=735a28>J</col>: Farming Guild");
		keybinds.putJewelleryBoxLine("<col=735a28>Shift+F</col>: <shad=ffffff>Farming Guild");
		keybinds.gameLine("<col=735a28>3</col>: Ferox Enclave");
		keybinds.putJewelleryBoxLine("Ferox Enclave");
		keybinds.gameLine("<col=735a28>9</col>: Wintertodt Camp");
		keybinds.putJewelleryBoxLine("<col=735a28>9</col>: Wintertodt Camp");

		assertEquals("O: Barbarian Outpost", keybinds.applyJewelleryBox("6: Barbarian Outpost"));
		assertEquals("Shift+F: Farming Guild", keybinds.applyJewelleryBox("J: Farming Guild"));
		assertEquals("Ferox Enclave", keybinds.applyJewelleryBox("3: Ferox Enclave"));
		assertEquals("9: Wintertodt Camp", keybinds.applyJewelleryBox("9: Wintertodt Camp"));
		// Lines never seen keep the game's key.
		assertEquals("1: Emir's Arena", keybinds.applyJewelleryBox("1: Emir's Arena"));
		assertNull(keybinds.applyJewelleryBox(null));
	}

	@Test
	public void testJewelleryBoxLineWithoutGameLineIsIgnored()
	{
		keybinds.putJewelleryBoxLine("<col=735a28>O</col>: Barbarian Outpost");

		verify(coordinator, never()).pohChanged(any());
		assertEquals("6: Barbarian Outpost", keybinds.applyJewelleryBox("6: Barbarian Outpost"));
	}

	@Test
	public void testJewelleryBoxKeysPersist()
	{
		ConfigManager configManager = mock(ConfigManager.class);
		PohService persisted = new PohService(configManager);
		persisted.gameLine("J: Farming Guild");
		persisted.putJewelleryBoxLine("Shift+F: Farming Guild");
		persisted.gameLine("3: Ferox Enclave");
		persisted.putJewelleryBoxLine("Ferox Enclave");
		persisted.persistIfDirty();

		verify(configManager).setRSProfileConfiguration(
			eq("shortestpath"),
			eq(PohService.JEWELLERY_BOX_CONFIG_KEY),
			eq("2|3=|J=Shift+F"));
	}

	@Test
	public void testUnkeyedLinesDoNotDisturbKeyedNeighbours()
	{
		keybinds.putFromDialogLine("1: Harmony Island");
		keybinds.putFromDialogLine("<img=42>");
		keybinds.putFromDialogLine("");
		keybinds.putFromDialogLine("4: Varrock");

		assertEquals("1: Harmony Island Portal", keybinds.apply("Harmony Island Portal"));
		assertEquals("4: Varrock Portal", keybinds.apply("Varrock Portal"));
	}

	@Test
	public void testLegacyStoredDataIsDiscarded()
	{
		// Pre-versioning payloads can hold position-derived keys that were
		// never bound; they must not load.
		Map<String, String> keys = new HashMap<>();
		PohService.deserialize("ghorrock=K|waterbirth island=F3", keys);

		assertEquals(Map.of(), keys);
	}

	@Test
	public void testMenuRebuildDropsUnassignedSlots()
	{
		keybinds.putFromDialogLine("1: Harmony Island");
		keybinds.putFromDialogLine("F3: Waterbirth Island");

		// Reopening the menu re-observes the current bindings; the unassigned
		// Waterbirth slot produces no line, so its stale key must be dropped.
		keybinds.dialogOpened();
		keybinds.putFromDialogLine("1: Harmony Island");

		assertEquals("1: Harmony Island Portal", keybinds.apply("Harmony Island Portal"));
		assertEquals("Waterbirth Island Portal", keybinds.apply("Waterbirth Island Portal"));
	}

	@Test
	public void testRefreshAfterReopenDropsStaleKeys()
	{
		keybinds.putFromDialogLine("F3: Waterbirth Island");
		keybinds.dialogOpened();

		Map<String, String> parsed = new HashMap<>();
		parsed.put("harmony island", "1");
		keybinds.replaceIfPresent(parsed);

		assertEquals("1: Harmony Island Portal", keybinds.apply("Harmony Island Portal"));
		assertEquals("Waterbirth Island Portal", keybinds.apply("Waterbirth Island Portal"));
	}
}
