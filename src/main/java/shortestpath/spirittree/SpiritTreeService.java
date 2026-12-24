package shortestpath.spirittree;

import java.util.*;
import java.util.regex.*;
import javax.inject.*;
import lombok.*;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.InterfaceID;
import net.runelite.client.util.Text;
import net.runelite.client.config.ConfigManager;
import shortestpath.requirement.*;
import shortestpath.scheduler.RefreshCoordinator;
import shortestpath.settings.*;
import shortestpath.widgets.GameWidgets;

/**
 * Per-account availability state for the five plantable spirit tree patches
 * (Port Sarim, Etceteria, Brimhaven, Hosidius, Farming Guild). Detection is a
 * union of three sources:
 * <ul>
 *   <li>in-region {@code FARMING_TRANSMIT_*} varbit samples — authoritative, but
 *       only while the player stands in the patch's region: those varbits are
 *       region-scoped scratch slots shared between patches (A serves Port Sarim
 *       and Farming Guild, B serves Etceteria and Brimhaven), so reading them
 *       for any other region would corrupt a different patch's state.</li>
 *   <li>the spirit tree travel menu parse — authoritative for the patches it
 *       lists (a greyed row means planted but not usable).</li>
 *   <li>RSProfile-persisted observations, so discovered trees stay routable
 *       across client restarts.</li>
 * </ul>
 * A stale positive is worse than a miss for a router, so any authoritative
 * observation that reports a patch cleared, diseased, dead, or not grown
 * evicts the persisted travelable entry for that patch.
 */
@Singleton
@RequiredArgsConstructor(onConstructor_ = @Inject)
public class SpiritTreeService
{
	/**
	 * The persisted config group — mirrors the {@code @ConfigGroup} value on
	 * {@link shortestpath.ShortestPathConfig}. Kept as a literal so this leaf
	 * package neither reads annotations reflectively nor references the plugin
	 * class; a divergence would surface as every persisted read/write missing
	 * its namespace.
	 */

	private static final String CONFIG_KEY_PREFIX = "spiritTree.";

	private static final String KEY_COLOUR = "<col=735a28>";
	private static final String KEY_COLOUR_NEW = "<col=ffffff>";
	/** A menu row after its key colour: the key, the grey a tree that cannot be used is drawn in, and its name. */
	private static final Pattern ROW = Pattern.compile("(.+)</col>: (<col=5f5f5f>)?(.+)");

	// Patch metadata (region-scoped varbit + tile bounds) lives on the
	// requirement side in SpiritTreePatches — this service reads it through
	// the one-way spirittree -> requirement edge.

	private final ConfigManager configManager;
	private final Client client;
	private final RefreshCoordinator coordinator;
	private final GameWidgets gameWidgets;
	// patch name -> last observed availability value (20 = grown and
	// travelable). Published as immutable snapshots (copy-on-write writes)
	// so readers on any thread can never iterate a half-mutated map.
	private volatile Map<String, Integer> observedValues = Map.of();
	private volatile Map<String, Integer> lastPersistedValues = Map.of();
	private boolean dirty;
	// Player region seen on the previous game tick (and at which tick), and
	// the region considered settled for transmit-slot sampling.
	private int lastPlayerRegionID = -1;
	private int lastPlayerRegionTick = -1;
	private int settledRegionID = -1;

	/**
	 * The resolved travelable-tree set as last published. Tri-state by
	 * contract: {@code null} while no detection source has produced an
	 * observation (consumers stay conservative), an empty set when every
	 * observed patch reported unusable, and the resolved names otherwise.
	 * The returned set is immutable — publication is a single volatile
	 * write; the engine's capture step reads it through
	 * {@code getAvailableSpiritTrees()}.
	 */
	@Getter @Setter(AccessLevel.PACKAGE) private volatile Set<String> availableSpiritTrees;

	static boolean spiritTreeTravelable(int varbitValue)
	{
		// Matches PatchImplementation.SPIRIT_TREE: 0-7 weeds, 8-19 growing,
		// 21-31 diseased, 32-43 dead, 44 grown but check-health-only,
		// 45-63 weeds. Only exactly 20 is a grown, travelable tree.
		return varbitValue == 20;
	}

	/**
	 * Records the player's region for this game tick. The
	 * {@code FARMING_TRANSMIT_*} slots are repopulated for the new region
	 * after a region change, so a read taken on the entry tick can still
	 * carry the previous region's patch values. Sampling is only allowed
	 * once the same region has been seen on two consecutive ticks —
	 * {@link #isRegionSettled(int)}. Pass -1 when the player location is
	 * unknown; any gap (region change, loading tick, logout) un-settles.
	 * (Same region-stability guard as TimeTrackingPlugin.onGameTick.)
	 */
	void notePlayerRegion(int regionID, int tickCount)
	{
		settledRegionID = regionID != -1
			&& regionID == lastPlayerRegionID
			&& tickCount == lastPlayerRegionTick + 1
			? regionID : -1;
		lastPlayerRegionID = regionID;
		lastPlayerRegionTick = tickCount;
	}

	/**
	 * Whether the given region has been the player's region for at least two
	 * consecutive recorded ticks — i.e. a {@code FARMING_TRANSMIT_*} read for
	 * that region can no longer be a stale leftover from the previous region.
	 */
	boolean isRegionSettled(int regionID)
	{
		return regionID != -1 && settledRegionID == regionID;
	}

	static String configKey(String patchName)
	{
		if (!SpiritTreePatches.isPatch(patchName))
		{
			return null;
		}
		return CONFIG_KEY_PREFIX + SpiritTreePatches.regionForPatch(patchName)
			+ "." + SpiritTreePatches.varbitForPatch(patchName);
	}

	/**
	 * Persisted value shape, mirroring the FarmingTracker:
	 * {@code "<value>:<unixtime>"}.
	 */
	static String serializeObserved(int value, long unixTimeSeconds)
	{
		return value + ":" + unixTimeSeconds;
	}

	/**
	 * Strict inverse of {@link #serializeObserved}: returns the stored value,
	 * or null for anything malformed — persisted config is untrusted input.
	 */
	static Integer parseStoredValue(String stored)
	{
		String[] parts = stored == null ? new String[0] : stored.split(":", -1);
		if (parts.length != 2)
		{
			return null;
		}
		try
		{
			Long.parseLong(parts[1]);
			return Integer.parseInt(parts[0]);
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	/**
	 * Applies an in-region varbit sample for one patch. The caller must only
	 * call this while the player is inside the patch's mapped region — the
	 * varbits are region-scoped and mean different patches elsewhere.
	 * Returns a route-invalidating fact when the resolved set of travelable
	 * trees changed, null otherwise.
	 */
	TreeChange applyVarbitSample(String patchName, int varbitValue)
	{
		if (!SpiritTreePatches.isPatch(patchName))
		{
			return null;
		}
		boolean before = isTravelable(patchName);
		Integer previous = observedValues.get(patchName);
		if (previous == null || previous.intValue() != varbitValue)
		{
			Map<String, Integer> next = new HashMap<>(observedValues);
			next.put(patchName, varbitValue);
			observedValues = Collections.unmodifiableMap(next);
			dirty = true;
		}
		return isTravelable(patchName) != before
			? new TreeChange("varbit:" + patchName, Set.of(Effect.ROUTE_INVALIDATING))
			: null;
	}

	/**
	 * Applies a travel-menu parse. The menu is authoritative for the patches it
	 * lists (greyed or not); patches it does not list keep their existing
	 * state — a partial snapshot never shrinks unvisited entries.
	 * Returns a route-invalidating fact when the resolved set of travelable
	 * trees changed, null otherwise.
	 */
	TreeChange applyMenuSnapshot(Set<String> listedTreeNames, Set<String> availableTreeNames)
	{
		if (listedTreeNames == null || availableTreeNames == null)
		{
			return null;
		}
		boolean changed = false;
		for (String name : listedTreeNames)
		{
			if (!SpiritTreePatches.isPatch(name))
			{
				continue;
			}
			changed |= applyVarbitSample(name, availableTreeNames.contains(name) ? 20 : 0) != null;
		}
		return changed
			? new TreeChange("menu", Set.of(Effect.ROUTE_INVALIDATING))
			: null;
	}

	/**
	 * The union of all detection sources: planted patches currently known to be
	 * grown and usable. Empty when nothing observed is travelable.
	 */
	public Set<String> getTravelableTrees()
	{
		Set<String> trees = new HashSet<>(observedValues.keySet());
		trees.removeIf(tree -> !isTravelable(tree));
		return trees;
	}

	/**
	 * Same as {@link #getTravelableTrees} but null while no detection source has
	 * produced any observation — lets the consumer stay conservative
	 * ("never checked") instead of asserting an empty set.
	 */
	public Set<String> getTravelableTreesOrNull()
	{
		return observedValues.isEmpty() ? null : getTravelableTrees();
	}

	/**
	 * Resolves the effective travelable set from every detection source — a
	 * live in-region {@code FARMING_TRANSMIT_*} varbit sample, recorded
	 * observations (RSProfile persistence + menu union), or — when the
	 * service runs detached (no config manager: tests, dashboard harness)
	 * — the live sample merged into the published set alone. An empty
	 * resolved set means every observed patch reported unusable and blocks
	 * planted-tree transports honestly; the unresolved {@code null} is kept
	 * while no source has produced any observation.
	 * <p>
	 * Client thread only, called from the engine's transport refresh.
	 */
	public void refreshAvailability(PlayerStateSource source)
	{
		String inRegionPatch = null;
		WorldPoint worldLocation = source.localPlayerWorldLocation();
		// Varbits are not transmitted while a modal widget is open; skip the
		// live sample (but not the patch-state resolution below) rather than
		// attribute a stale shared-slot value to the wrong patch. On the
		// region-entry tick the slot can likewise still carry the previous
		// region's values, so a tracked service samples only once the region
		// has settled; a detached service has no settled record to gate on.
		if (worldLocation != null && !source.modalWidgetOpen()
			&& (configManager == null
				|| isRegionSettled(worldLocation.getRegionID())))
		{
			inRegionPatch = SpiritTreePatches.patchNameForRegion(worldLocation.getRegionID());
		}

		if (configManager != null)
		{
			if (inRegionPatch != null)
			{
				// In-region sample is authoritative for this patch — a non-20
				// read evicts any stale persisted or menu-derived positive.
				applyVarbitSample(inRegionPatch,
					source.varbit(SpiritTreePatches.varbitForPatch(inRegionPatch)));
			}
			Set<String> resolved = getTravelableTreesOrNull();
			if (resolved != null)
			{
				publish(resolved);
			}
		}
		else if (inRegionPatch != null)
		{
			int varbitValue = source.varbit(SpiritTreePatches.varbitForPatch(inRegionPatch));
			Set<String> resolved = availableSpiritTrees == null
				? new HashSet<>() : new HashSet<>(availableSpiritTrees);
			if (spiritTreeTravelable(varbitValue))
			{
				resolved.add(inRegionPatch);
			}
			else
			{
				resolved.remove(inRegionPatch);
			}
			publish(resolved);
		}
	}

	/**
	 * Per-tick driver: notes the player's region, samples the in-region
	 * patch varbit once the region has settled, flushes persistence, and
	 * declares a route-invalidating fact to the coordinator when the
	 * resolved set changed.
	 */
	public void onGameTick()
	{
		if (client == null)
		{
			return;
		}

		Player localPlayer = client.getLocalPlayer();
		WorldPoint worldLocation = localPlayer == null ? null : localPlayer.getWorldLocation();
		int playerRegion = worldLocation == null ? -1 : worldLocation.getRegionID();
		notePlayerRegion(playerRegion, client.getTickCount());
		TreeChange change = null;
		if (localPlayer != null
			// Varbits are not transmitted while a modal widget is open; a stale
			// read of the shared slot could carry another patch's value.
			&& !ClientPlayerStateSource.modalWidgetOpen(client)
			// On the region-entry tick the slot can still carry the previous
			// region's values; only sample once the region has settled.
			&& isRegionSettled(playerRegion))
		{
			// The FARMING_TRANSMIT_* varbits are region-scoped scratch slots, so
			// a planted spirit tree's varbit is only meaningful while standing in
			// that patch's region. Sample only on a region match.
			String spiritTreePatch = SpiritTreePatches.patchNameForRegion(playerRegion);
			if (spiritTreePatch != null)
			{
				change = applyVarbitSample(spiritTreePatch,
					client.getVarbitValue(SpiritTreePatches.varbitForPatch(spiritTreePatch)));
				if (change != null)
				{
					publish(getTravelableTrees());
				}
			}
		}

		// Persist after the same-tick sample so a fresh observation is written
		// on this tick rather than waiting for the next one.
		persistIfDirty();

		declare(change);
	}

	/**
	 * Scrapes a freshly opened spirit tree travel menu and applies the
	 * listed/available snapshot. Declares a route-invalidating fact to the
	 * coordinator when the resolved set changed; unrelated menus and
	 * unchanged parses declare nothing.
	 */
	public void onMenuOpened(boolean useNewMenu)
	{
		// Referencing
		// https://github.com/trs/runelite-teleport-maps/blob/e006270494500ab8e4826903b377bb945ca9fc96/src/main/java/com/mjhylkema/TeleportMaps/components/adventureLog/SpiritTreeMap.java#L141

		if (gameWidgets == null)
		{
			return;
		}

		List<String> texts = useNewMenu
			? gameWidgets.childTexts(InterfaceID.MENU_NEW, 9)
			: gameWidgets.childTexts(InterfaceID.MENU, 3);
		if (texts.isEmpty())
		{
			return;
		}

		// Tree Gnome Village is always the first row and always available, so an
		// exact content match identifies the spirit tree menu. Interface group
		// MENU is a shared container (other MISCB_IF users load on the same
		// group), and this parse now runs on every load, so a loose check could
		// persist a false observation from an unrelated interface.
		if (!((useNewMenu ? KEY_COLOUR_NEW : KEY_COLOUR) + "1</col>: Tree Gnome Village").equals(texts.get(0)))
		{
			return;
		}

		MenuSnapshot snapshot = parseSpiritTreeMenuRows(texts, useNewMenu);

		// The menu is authoritative for the patches it lists; persisted and
		// in-region-varbit observations fill the patches the menu never covered.
		TreeChange change = applyMenuSnapshot(snapshot.listed, snapshot.available);
		if (change != null)
		{
			publish(getTravelableTrees());
		}
		declare(change);
	}

	/**
	 * Parses the ordered row texts of a spirit tree menu container into the
	 * listed/available patch-name sets. Package-private for tests.
	 */
	static MenuSnapshot parseSpiritTreeMenuRows(List<String> texts, boolean useNewMenu)
	{
		String colour = useNewMenu ? KEY_COLOUR_NEW : KEY_COLOUR;
		MenuSnapshot snapshot = new MenuSnapshot();

		for (String text : texts)
		{
			if (text == null || !text.startsWith(colour))
			{
				continue;
			}
			Matcher matcher = ROW.matcher(text.substring(colour.length()));
			if (matcher.matches())
			{
				String name = Text.removeTags(matcher.group(3)).trim();
				snapshot.listed.add(name);
				if (matcher.group(2) == null)
				{
					snapshot.available.add(name);
				}
			}
		}

		return snapshot;
	}

	/**
	 * Reloads the persisted observations for the active profile. A profile
	 * reload always re-resolves state, so the declared fact is
	 * unconditional, matching the unconditional restart the shell used to
	 * apply.
	 */
	public void loadFromProfile()
	{
		dirty = false;
		// Build the replacement maps locally and publish them as one
		// assignment each — a concurrent reader sees the old or the new
		// snapshot, never a cleared or half-repopulated map.
		Map<String, Integer> observed = new HashMap<>();
		if (configManager != null)
		{
			for (String patchName : SpiritTreePatches.patchNames())
			{
				Integer value = parseStoredValue(configManager.getRSProfileConfiguration(
					Settings.CONFIG_GROUP, configKey(patchName)));
				if (value != null)
				{
					observed.put(patchName, value);
				}
			}
		}
		observedValues = Map.copyOf(observed);
		lastPersistedValues = observedValues;
		// A profile reload always re-resolves state — the declared fact is
		// unconditional, matching the shell's unconditional restart today.
		publish(getTravelableTreesOrNull());
		declare(new TreeChange("profile", Set.of(Effect.ROUTE_INVALIDATING)));
	}

	public void persistIfDirty()
	{
		if (!dirty)
		{
			return;
		}
		dirty = false;
		if (configManager == null)
		{
			return;
		}
		long now = System.currentTimeMillis() / 1000L;
		Map<String, Integer> persisted = new HashMap<>(lastPersistedValues);
		for (Map.Entry<String, Integer> entry : observedValues.entrySet())
		{
			Integer last = persisted.get(entry.getKey());
			if (spiritTreeTravelable(entry.getValue()))
			{
				if (last != null && last.equals(entry.getValue()))
				{
					continue;
				}
				configManager.setRSProfileConfiguration(Settings.CONFIG_GROUP,
					configKey(entry.getKey()), serializeObserved(entry.getValue(), now));
				persisted.put(entry.getKey(), entry.getValue());
			}
			else if (last != null)
			{
				// An absent key means "never observed", so a non-travelable
				// observation removes the entry — including a legacy "0:<ts>"
				// residue — rather than leaving a dead value on the profile.
				// lastPersistedValues holds no marker for an absent key, so a
				// repeat non-travelable flush does not unset twice.
				configManager.unsetRSProfileConfiguration(Settings.CONFIG_GROUP,
					configKey(entry.getKey()));
				persisted.remove(entry.getKey());
			}
		}
		lastPersistedValues = Map.copyOf(persisted);
	}

	/**
	 * Hands an admitted fact to the refresh coordinator. Detached
	 * instances (built with a null coordinator) carry none, so the declare
	 * no-ops there; a null fact declares nothing, mirroring the return-null
	 * convention the shell's mapper used to guard.
	 */
	private void declare(TreeChange change)
	{
		if (change != null && coordinator != null)
		{
			coordinator.treeSetChanged(change);
		}
	}

	/**
	 * Single-point publication of the resolved set: one volatile write of an
	 * immutable copy, so a reader on the pathfinder thread can never observe
	 * a half-built set. {@code null} publishes the unresolved state verbatim.
	 */
	private void publish(Set<String> resolved)
	{
		availableSpiritTrees = resolved == null ? null : Set.copyOf(resolved);
	}

	private boolean isTravelable(String patchName)
	{
		Integer value = observedValues.get(patchName);
		return value != null && spiritTreeTravelable(value);
	}

	static final class MenuSnapshot
	{
		final Set<String> listed = new HashSet<>();
		final Set<String> available = new HashSet<>();
	}
}
