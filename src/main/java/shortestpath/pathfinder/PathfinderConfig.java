package shortestpath.pathfinder;

import java.util.*;

import lombok.*;
import net.runelite.api.*;
import net.runelite.api.gameval.VarbitID;
import shortestpath.requirement.model.*;
import shortestpath.poh.*;
import shortestpath.*;
import shortestpath.spirittree.SpiritTreeService;
import shortestpath.settings.*;
import shortestpath.items.*;
import shortestpath.leagues.LeagueModeState;
import shortestpath.pathfinder.astar.*;
import shortestpath.pathfinder.sailing.*;
import shortestpath.requirement.*;
import shortestpath.transport.*;
import shortestpath.sailing.*;

@SuppressWarnings("SameParameterValue")
public class PathfinderConfig implements RequirementHooks
{
	private static final List<DestinationRequirements> NO_BANK_REQUIREMENTS = List.of(DestinationRequirements.EMPTY);

	private final ThreadLocal<CollisionMap> map;
	/**
	 * All transports by origin. The WorldPointUtil.UNDEFINED key is used for transports centered on the player.
	 */
	// Flat list of every loaded transport. refreshTransports only ever iterates these (the origin
	// is re-derived from each transport), so the per-origin Set/HashMap/Integer-key map the loader
	// produces is flattened here and not retained (issue #491).
	private final Transport[] allTransports;
	// The teleports usable from anywhere (no origin tile), whether or not the player can use them.
	private final Transport[] allTeleports;
	/**
	 * Every tile any loaded transport lands on. Transports can place the player onto
	 * collision-blocked tiles (e.g. fairy rings), so a blocked target is still
	 * potentially reachable when it is a transport destination.
	 */
	private final Set<Integer> transportDestinations = new HashSet<>();
	/**
	 * Display view of every loaded transport, grouped by origin tile with POH origins
	 * collapsed into the landing tile (same layout as the available-transport display
	 * view). Used by overlays to render unavailable transports alongside available ones.
	 */
	@Getter
	private final PrimitiveIntHashMap<Transport[]> allDisplayTransports;
	private final Map<String, Set<Integer>> allDestinations;
	private final Map<String, Set<Integer>> filteredDestinations;
	/**
	 * Per packed tile, one entry per bank.tsv row; the bank is usable when any row is met.
	 */
	private final Map<Integer, List<DestinationRequirements>> bankRequirements;
	// Targets filterLocations set aside, with their required items, until they become valid again.
	private final Map<Integer, Target> filteredTargets = new LinkedHashMap<>(4);
	private final Client client;
	private final Settings settings;
	/** Transport types the settings and quest state allow, set each refresh. */
	private final Set<TransportType> enabledTypes = EnumSet.noneOf(TransportType.class);
	/** Each transport type's cost setting by ordinal, read each refresh. */
	private final int[] typeCosts = new int[TransportType.values().length];
	private TeleportationItem teleportationItemSetting = TeleportationItem.NONE;

	/**
	 * The single reader of client player state for the capture path. Every
	 * getter throws off the client thread, so a caller that skips the thread
	 * fails loudly instead of silently skipping the refresh.
	 */
	private final PlayerStateSource playerStateSource;
	@Getter
	private final LeagueModeState leagueModeState = new LeagueModeState();
	/**
	 * What the player held at the last {@link #refresh()}, collected on the client thread and read
	 * by searches when they are created.
	 */
	@Getter
	private HeldItems heldItems = HeldItems.NONE;
	// The spirit-tree seam: owns detection, persistence and the published
	// travelable-tree set that each refresh's RequirementContext snapshots.
	// The plugin wires the injected singleton in production; harnesses and
	// tests keep the default detached instance, whose refresh arm merges a
	// live in-region sample into the published set without persistence.
	// null collaborators mean detached
	@Setter private SpiritTreeService spiritTreeService = new SpiritTreeService(null, null, null, null);

	/**
	 * The item-state seam: owns the live open-bank container that feeds the
	 * eligibility capture below. The plugin wires the injected singleton in
	 * production; harnesses and tests keep the default detached instance.
	 */
	@Setter private ItemStateService itemStateService = new ItemStateService(null, null);

	/**
	 * The sailing seam: owns the boat-state reads the derived sailing inputs
	 * below draw from. The plugin wires the injected singleton in production;
	 * harnesses and tests keep the default detached instance.
	 */
	@Setter private SailingService sailingService = new SailingService(null, null);

	/** What to take out at the route's bank stop, or {@code null} while the bank's contents are unknown. */
	public BankPickupAnalysis getBankPickup(List<PathStep> path, int bankIndex, ActiveSearch search)
	{
		Arrival arrival = search == null || search.getResult() == null ? null : search.getResult().getArrival();
		return itemStateService.bankItems() == null ? null : BankPickupAnalysis.analyze(this, path, bankIndex,
			arrival != null && arrival.picksUpItemsFromBank() ? arrival.getTarget().getRequiredItems() : null);
	}
	/**
	 * Bank tiles the player may use for path banking state (requirements satisfied). Rebuilt in {@link #refresh()}.
	 */
	// Refresh-written state below is read by the pathfinder executor thread;
	// volatile keeps the cross-thread contract explicit. The two availability
	// maps additionally travel together in
	// one volatile holder so a search never mixes sides of different refreshes.
	private volatile Set<Integer> accessibleBankTiles = Set.of();
	/**
	 * The banked/unbanked availability views of one refresh, published as a
	 * single volatile reference so a running search can never read one side
	 * from refresh N and the other from refresh N+1.
	 */
	private volatile List<TransportAvailability> transportAvailabilities =
		Collections.nCopies(2, new TransportAvailability.Builder(0).build());
	/**
	 * Client-state snapshot answering transport item-requirement questions for both
	 * pathfinding ({@link TransportEligibility#usable}) and the bank-pickup display.
	 * Rebuilt by {@link #refreshTransports} and lazily by {@link #getEligibility()} after
	 * {@link #invalidateEligibility()}.
	 */
	private TransportEligibility eligibility;
	private boolean eligibilityStale = true;
	/**
	 * The per-refresh gate chain, bound to the latest {@link RequirementContext}.
	 * {@link #rebuildAccessibleBankTiles} runs after {@link #refreshTransports}
	 * and evaluates bank destinations through this same chain, so both sides of
	 * a refresh share one snapshot and one definition of requirement
	 * satisfaction. {@code null} until the first successful transport refresh.
	 */
	private Requirements requirements;
	/**
	 * The seam the gate chain reads the protected override hooks through.
	 * {@link ConfigHooks} delegates to {@link #getQuestState},
	 * {@link #varbitChecks} and {@link #varPlayerChecks} so subclass overrides
	 * stay live for transport and bank-destination verdicts alike.
	 */

	/**
	 * Reference that points to either allDestinations or filteredDestinations
	 */
	private volatile Map<String, Set<Integer>> destinations;
	@Getter
	private volatile long calculationCutoffMillis;
	@Getter
	private volatile int unreachableTargetDistance;
	@Getter
	private volatile boolean collisionAwareBlockedTargets;
	@Getter
	private volatile double aStarHeuristicWeight = 1;
	@Getter
	private volatile boolean avoidWilderness;
	// POH-specific settings (not tied to a single TransportType)
	private volatile boolean includeBankPath;

	@Getter
	private volatile Set<Unlock> unlocks = Set.of();
	/**
	 * Packed destinations of the balloon routes whose log basket the player
	 * declared stocked via {@code balloonLogBasketRoutes}. The eligibility
	 * snapshot grants {@link Unlock#BALLOON_LOG_BASKET} only to a balloon
	 * transport landing on one of these tiles — the legacy
	 * {@code unlockBalloonLogBasket} flag no longer adds the unlock globally;
	 * it only derives the route set's unwritten-key default.
	 */
	private volatile Set<Integer> balloonLogBasketDestinations = Set.of();
	/**
	 * Item ids the player excluded from routing via the hidden
	 * {@code blockedTeleportItems} CSV ({@code id} records), and per-item
	 * tiles-saved threshold overrides from {@code id:N} records. Reparsed on
	 * every {@link #refresh()}; the blocked set gates the candidate set in
	 * {@link shortestpath.requirement.Requirements} while the overrides feed
	 * {@link #getAdditionalTransportCost}.
	 */

	private volatile Map<Integer, Integer> itemThresholdOverrides = Map.of();

	private volatile int costConsumableTeleportationItems;
	@Getter
	private volatile int bankVisitCost;
	/** Banks outside preferredBankTiles cost otherBankCost on top of bankVisitCost. */
	private volatile Set<Integer> preferredBankTiles = Set.of();
	private volatile int otherBankCost;
	private volatile int currencyThreshold;
	/**
	 * Whether the player is aboard a boat, read from the sailing service's
	 * published snapshot — the volatile publication lives there now, so
	 * render-thread readers see the same value the refresh captured.
	 * Retained as a source-compatible accessor; plugin internals read the
	 * flag through {@link shortestpath.scheduler.PathRenderState#isOnSailingBoat()}.
	 */
	public boolean isOnSailingBoat()
	{
		return sailingService.getState().isAboard();
	}
	/** Whether routes sail the player's boats: "Sail on boats" on, logged in. */
	private volatile boolean sailingBoats;
	private volatile int boatRecoveryThreshold;
	/** Sailing the player's boats between moorings, as transports ({@link SailingTransports}). */
	private volatile SailingTransports sailingTransports = SailingTransports.NONE;

	public PathfinderConfig(Client client, Settings settings)
	{
		this(client, settings, SplitFlagMap.fromResources(), PohService.remapPohDestinations(ResourceLoader.transports()),
			ResourceLoader.destinations(), ResourceLoader.bankRequirements());
	}

	/**
	 * Lets the test twin pass cached resources instead of parsing them anew
	 * for every config; {@code transports} must already be POH-remapped.
	 */
	protected PathfinderConfig(Client client, Settings settings,
		SplitFlagMap mapData, Map<Integer, Set<Transport>> transports,
		Map<String, Set<Integer>> allDestinations,
		Map<Integer, List<DestinationRequirements>> bankRequirements)
	{
		this.client = client;
		this.settings = settings;
		this.playerStateSource = new ClientPlayerStateSource(client);
		this.map = ThreadLocal.withInitial(() -> new CollisionMap(mapData));
		this.allTransports = transports.values().stream().flatMap(Set::stream).toArray(Transport[]::new);
		TransportAvailability.Builder display = new TransportAvailability.Builder(allTransports.length);
		for (Transport transport : allTransports)
		{
			display.add(transport);
			transportDestinations.add(transport.getDestination());
		}
		display.remapPohTransports();
		TransportAvailability displayData = display.build();
		this.allTeleports = displayData.getUsableTeleports();
		this.allDisplayTransports = displayData.getDisplayTransports();
		this.allDestinations = allDestinations;
		this.filteredDestinations = filterDestinations(allDestinations);
		this.destinations = allDestinations;
		this.bankRequirements = bankRequirements;
	}

	/**
	 * Pure combat-level formula, extracted for testability; the canonical
	 * implementation lives on {@link PlayerStateSource} so the capture path
	 * and this shim always agree.
	 */
	static int computeCombatLevel(int attack, int strength, int defence, int hitpoints, int magic, int ranged, int prayer)
	{
		return PlayerStateSource.computeCombatLevel(attack, strength, defence, hitpoints, magic, ranged, prayer);
	}

	public CollisionMap getMap()
	{
		return map.get();
	}

	/**
	 * WARNING: This method collapses the banked/unbanked transport distinction into a single view.
	 * <p>
	 * It exists only for legacy display-oriented callers such as overlays which want a coarse
	 * "currently relevant" set of transports to render. It must not be used for path-state-sensitive
	 * logic, because transport availability now depends on whether a path has visited a bank.
	 * <p>
	 * Use {@link #getTransportAvailability(BankVisitState)}, {@link #getTransportsPacked(BankVisitState)}, or
	 * {@link #getUsableTeleports(BankVisitState)} for pathfinding and path analysis code.
	 */
	public PrimitiveIntHashMap<Transport[]> getTransports()
	{
		return getTransportAvailability(includeBankPath ? BankVisitState.BANKED : BankVisitState.CARRIED)
			.getDisplayTransports();
	}

	public PrimitiveIntHashMap<Transport[]> getTransportsPacked(BankVisitState bankVisitState)
	{
		return getTransportAvailability(bankVisitState).getTransportsPacked();
	}

	public Transport[] getUsableTeleports(BankVisitState bankVisitState)
	{
		return getTransportAvailability(bankVisitState).getUsableTeleports();
	}

	public TransportAvailability getTransportAvailability(BankVisitState bankVisitState)
	{
		return transportAvailabilities.get(bankVisitState.ordinal());
	}

	public boolean isBankPathEnabled()
	{
		return includeBankPath;
	}

	/** Snapshot the already-evaluated account/config state for the A* graph. */

	/**
	 * As {@link #prepareAStarRoutingAccount(boolean)}; {@code targetsNeedBank} lets the route visit
	 * a bank even when {@code includeBankPath} is off, for a target whose items are in the bank.
	 * The banked layer's transports still follow the settings, so that alone unlocks no teleports.
	 * A bank within the Other Bank Threshold of {@code start} counts as preferred, so a route that
	 * starts beside a bank never leaves it for a preferred one further away.
	 */
	public PreparedRoutingAccount prepareAStarRoutingAccount(boolean allowTransports, boolean targetsNeedBank, int start)
	{
		Set<Integer> preferred = preferredBankTiles;
		if (!preferred.isEmpty() && start != WorldPointUtil.UNDEFINED)
		{
			preferred = new HashSet<>(preferred);
			preferred.addAll(PreferredBanks.near(start, otherBankCost));
		}
		return PreparedRoutingAccount.compile(
			getTransportAvailability(BankVisitState.CARRIED), getTransportAvailability(BankVisitState.BANKED),
			includeBankPath || targetsNeedBank, accessibleBankTiles, bankVisitCost, preferred,
			otherBankCost, allowTransports, this::getAdditionalTransportCost);
	}

	/**
	 * This query's sailing capability: the account's boats ({@link #sailingFleet}) and the moorings whose
	 * requirements it meets. {@link PreparedSailingCapability#NONE} unless a boat can be sailed. Client thread
	 * only, like {@link #prepareAStarRoutingAccount}: requirements read this refresh's account state.
	 */
	public PreparedSailingCapability prepareSailingCapability()
	{
		SailingFleet fleet = sailingFleet();
		if (fleet.aboard() == null && fleet.boats().isEmpty())
		{
			return PreparedSailingCapability.NONE;
		}
		TransportEligibility items = getEligibility();
		return new PreparedSailingCapability(fleet, usableMoorings(), sailingTransports, items::usable);
	}

	// The requirements of the banks and the moorings, whose quests and vars no transport may declare
	private List<DestinationRequirements> destinationRequirements()
	{
		List<DestinationRequirements> requirements = new ArrayList<>();
		for (List<DestinationRequirements> atBank : bankRequirements.values()) requirements.addAll(atBank);
		for (SailingMooring mooring : SailingMoorings.all()) requirements.add(mooring.requirements());
		return requirements;
	}

	// The moorings whose requirements the account meets
	private List<SailingMooring> usableMoorings()
	{
		List<SailingMooring> usable = new ArrayList<>();
		for (SailingMooring mooring : SailingMoorings.all())
		{
			if (requirements.satisfied(mooring.requirements())) usable.add(mooring);
		}
		return usable;
	}

	/**
	 * The player's boats as far as the game shows them, with "Sail on boats" on ({@link SailingFleet#of}).
	 * An account model that knows its boats overrides this.
	 */
	protected SailingFleet sailingFleet()
	{
		if (!sailingBoats)
		{
			return SailingFleet.NONE;
		}
		return SailingFleet.of(sailingService.getState(), boatRecoveryThreshold);
	}

	public boolean hasDestination(String destinationType)
	{
		return destinations.containsKey(destinationType);
	}

	public Set<Integer> getDestinations(String destinationType)
	{
		return destinations.get(destinationType);
	}

	/**
	 * Whether standing on this tile may flip the path into {@link BankVisitState#BANKED} (inventory-from-bank) state.
	 */
	public boolean bankAccessible(int packedPosition)
	{
		return accessibleBankTiles.contains(packedPosition);
	}

	private void refreshTransportTypes()
	{
		// Teleport items and teleport tablets each have a panel switch and both follow the one item mode,
		// which reads as None once both switches are off, so neither type nor the bank path it implies applies
		boolean itemsOn = settings.bool(ConfigKey.TELEPORTATION_ITEMS_ENABLED);
		boolean tabletsOn = settings.bool(ConfigKey.USE_TELEPORTATION_TABLETS);
		teleportationItemSetting = itemsOn || tabletsOn
			? settings.get(ConfigKey.USE_TELEPORTATION_ITEMS) : TeleportationItem.NONE;
		enabledTypes.clear();
		for (TransportType type : TransportType.values())
		{
			boolean enabled;
			if (type.isItemTeleport() || type == TransportType.TELEPORTATION_BOX)
			{
				// Controlled by the teleportation item mode and the family's own switch
				enabled = teleportationItemSetting != TeleportationItem.NONE
					&& (type == TransportType.TELEPORTATION_TABLET ? tabletsOn : itemsOn);
			}
			else if (type == TransportType.TELEPORTATION_PORTAL_POH)
			{
				enabled = !settings.<Set<?>>get(ConfigKey.POH_NEXUS_PORTALS).isEmpty();
			}
			else
			{
				enabled = !type.hasEnabledKey() || settings.bool(ConfigKey.forKey(type.getEnabledKey()));
			}
			if (enabled)
			{
				enabledTypes.add(type);
			}
			typeCosts[type.ordinal()] = type.hasCostKey() ? settings.num(ConfigKey.forKey(type.getCostKey())) : 0;
		}
	}

	private void disableUnless(TransportType type, boolean condition)
	{
		if (!condition)
		{
			enabledTypes.remove(type);
		}
	}

	public void refresh()
	{
		long evaluationTimeMinutes = currentTimeMinutes();
		calculationCutoffMillis = (long) settings.num(ConfigKey.CALCULATION_CUTOFF) * Constants.GAME_TICK_LENGTH;
		unreachableTargetDistance = settings.num(ConfigKey.UNREACHABLE_TARGET_DISTANCE_THRESHOLD);
		collisionAwareBlockedTargets = settings.bool(ConfigKey.COLLISION_AWARE_BLOCKED_TARGETS);
		// @Range only bounds the config panel, so also clamp overrides to the same 100-300% range.
		aStarHeuristicWeight = Math.max(100, Math.min(300,
			settings.num(ConfigKey.A_STAR_HEURISTIC_WEIGHT))) / 100.0;
		avoidWilderness = settings.bool(ConfigKey.AVOID_WILDERNESS);

		leagueModeState.refresh(playerStateSource);

		refreshTransportTypes();
		// POH-specific settings

		currencyThreshold = settings.num(ConfigKey.CURRENCY_THRESHOLD);
		boatRecoveryThreshold = Math.max(0, settings.num(ConfigKey.BOAT_RECOVERY_THRESHOLD));
		// Banked teleport items are only usable from the bankVisited path state, so a
		// mode that collects bank contents must also enable bank-path traversal —
		// otherwise the banked items are gathered but can never be offered.
		includeBankPath = settings.bool(ConfigKey.INCLUDE_BANK_PATH)
			|| TeleportationItemPolicy.includesBank(teleportationItemSetting);

		// Unlocks come from detected account state or config declarations.
		Set<Unlock> declaredUnlocks = EnumSet.noneOf(Unlock.class);
		Map.of(ConfigKey.UNLOCK_CANOE_AXE, Unlock.CANOE_AXE, ConfigKey.UNLOCK_XERICS_HONOUR, Unlock.XERICS_HONOUR,
			ConfigKey.UNLOCK_DRAGONTOOTH_PASSAGE, Unlock.DRAGONTOOTH, ConfigKey.USE_SPELLBOOK_SWAP, Unlock.SPELLBOOK_SWAP)
			.forEach((key, unlock) ->
			{
				if (settings.bool(key))
				{
					declaredUnlocks.add(unlock);
				}
			});
		if (client.getVarbitValue(VarbitID.KARAMJA_DIARY_ELITE_COMPLETE) == 1)
		{
			declaredUnlocks.add(Unlock.KARAMJA_ELITE);
		}

		unlocks = Collections.unmodifiableSet(declaredUnlocks);

		// The basket unlock is per balloon route: the configured
		// balloonLogBasketRoutes set becomes the packed destinations the
		// eligibility snapshot grants Unlock.BALLOON_LOG_BASKET to — never a
		// global declared unlock. An unwritten key reads the legacy
		// unlockBalloonLogBasket flag's default (all six or none).
		Set<BalloonRoute> basketRoutes = settings.get(ConfigKey.BALLOON_LOG_BASKET_ROUTES);
		Set<Integer> basketDests = new HashSet<>();
		if (basketRoutes != null)
		{
			for (BalloonRoute route : basketRoutes)
			{
				basketDests.add(route.getPackedDestination());
			}
		}
		balloonLogBasketDestinations = Set.copyOf(basketDests);

		// Player-declared per-item restrictions: a bare id blocks the item from
		// routing entirely, while id:N pins the tiles-saved threshold used to
		// price transports that reference the id. A rep@dest record blocks the
		// option of the family that representative id heads — the engine-facing
		// set holds the option's whole label-group destination set, expanded
		// here so a blocked option suppresses every tile variant it covers.
		// The map is frozen deep so the refresh snapshot can never observe a
		// later config edit through a shared inner set.
		Set<Integer> blockedItems = new HashSet<>();
		Map<Integer, Integer> thresholdOverrides = new HashMap<>();
		Map<Integer, Set<Integer>> optionBlocks = new HashMap<>();
		TeleportRestriction.parseBlocked(settings.get(ConfigKey.BLOCKED_TELEPORT_ITEMS), blockedItems,
			thresholdOverrides, optionBlocks);
		itemThresholdOverrides = Map.copyOf(thresholdOverrides);

		costConsumableTeleportationItems = settings.num(ConfigKey.COST_CONSUMABLE_TELEPORTATION_ITEMS);
		bankVisitCost = settings.num(ConfigKey.COST_BANK_VISIT);
		preferredBankTiles = Set.copyOf(PreferredBanks.tiles(settings.get(ConfigKey.PREFERRED_BANK)));
		otherBankCost = settings.num(ConfigKey.COST_OTHER_BANKS);

		// Reset the sailing dispatch inputs every refresh: the service owns the
		// boat-state reads and republishes its snapshot here unconditionally, so a
		// stale read (e.g. after logging out aboard a boat) can never keep the
		// search sailing when there is no boat
		sailingBoats = false;
		sailingService.refresh(playerStateSource);
		if (GameState.LOGGED_IN.equals(playerStateSource.gameState()))
		{
			sailingBoats = settings.bool(ConfigKey.USE_SAILING_MOVES);
			refreshTransports(evaluationTimeMinutes, blockedItems, TeleportRestriction.expandOptionDests(optionBlocks));
		}

		destinations = avoidWilderness ? filteredDestinations : allDestinations;
		rebuildAccessibleBankTiles();
	}

	private void rebuildAccessibleBankTiles()
	{
		Set<Integer> banks = new HashSet<>(destinations.getOrDefault("bank", Set.of()));
		if (requirements != null && GameState.LOGGED_IN.equals(playerStateSource.gameState()))
		{
			banks.removeIf(bank -> bankRequirements.getOrDefault(bank, NO_BANK_REQUIREMENTS).stream()
				.noneMatch(requirements::satisfied));
		}
		accessibleBankTiles = Collections.unmodifiableSet(banks);
	}

	protected long currentTimeMinutes()
	{
		return System.currentTimeMillis() / 60_000L;
	}

	/** The targets {@link #filterLocations} set aside until they become valid again. */
	public Set<Integer> getFilteredTargets()
	{
		return Set.copyOf(filteredTargets.keySet());
	}

	/**
	 * The targets still valid under the config, which might have invalidated some, e.g. those in the
	 * wilderness. Targets set aside here earlier come back once valid again, required items and all.
	 */
	public Targets filterLocations(Targets targets, boolean canReviveFiltered)
	{
		if (avoidWilderness)
		{
			List<Integer> valid = new ArrayList<>(targets.size());
			for (Target target : targets)
			{
				if (WildernessChecker.isInWilderness(target.getPoint()))
				{
					filteredTargets.put(target.getPoint(), target);
				}
				else
				{
					valid.add(target.getPoint());
				}
			}
			// All in the wilderness: route there anyway rather than nowhere.
			return valid.isEmpty() ? targets : targets.restrictTo(valid);
		}
		if (!canReviveFiltered)
		{
			return targets;
		}
		Targets kept = targets.plus(Targets.of(filteredTargets.values()));
		filteredTargets.clear();
		return kept;
	}

	/**
	 * Returns the user-configured additional cost for a given transport
	 */
	static Map<String, Set<Integer>> filterDestinations(Map<String, Set<Integer>> allDestinations)
	{
		Map<String, Set<Integer>> filtered = new HashMap<>();
		allDestinations.forEach((type, tiles) ->
		{
			Set<Integer> usable = new HashSet<>(tiles);
			usable.removeIf(WildernessChecker::isInWilderness);
			if (!usable.isEmpty())
			{
				filtered.put(type, usable);
			}
		});
		return filtered;
	}

	public int getAdditionalTransportCost(Transport transport)
	{
		// A pinned per-item threshold is the whole additional cost for a
		// transport referencing that item — the user declared its exact
		// tiles-saved value, so it replaces type-level and consumable pricing
		// rather than stacking on top of them.
		int thresholdOverride = memberThresholdOverride(transport);
		if (thresholdOverride > 0)
		{
			return thresholdOverride;
		}
		TransportType type = transport.getType();
		if (transport.isConsumable() && type.isItemTeleport())
		{
			return costConsumableTeleportationItems;
		}
		// Whistle charges are consumed too, on top of the type's own cost.
		int typeCost = typeCosts[type.ordinal()];
		return transport.isConsumable() && type == TransportType.QUETZAL_WHISTLE
			? typeCost + costConsumableTeleportationItems : typeCost;
	}

	/**
	 * Returns the differential cost for a transport type that shares destinations with another type.
	 * This cost is only applied when the transport is in delayed-visit competition with its partner,
	 * not globally against all other transport types.
	 */
	public int getDifferentialCost(Transport transport)
	{
		if (transport.getType().differentialCostKey() != null)
		{
			return settings.num(ConfigKey.forKey(transport.getType().differentialCostKey()));
		}
		return 0;
	}

	/**
	 * Largest {@code id:N} threshold override matching any item id the
	 * transport's requirements reference. Member ids include the staff and
	 * offhand substitutes of each branch — an override pinned on a substitute
	 * (e.g. a staff standing in for a rune) applies to the transport too.
	 * Scoped to the same item-teleport types as the restriction gate;
	 * returns 0 when nothing matches.
	 */
	private int memberThresholdOverride(Transport transport)
	{
		if (itemThresholdOverrides.isEmpty() || !TeleportRestriction.isItemTeleportType(transport.getType()))
		{
			return 0;
		}
		TransportItems itemRequirements = transport.getItemRequirements();
		if (itemRequirements == null)
		{
			return 0;
		}
		int max = 0;
		for (ItemRequirement requirement : itemRequirements.getRequirements())
		{
			for (ItemRequirement.Branch branch : requirement.getBranches())
			{
				for (int[] ids : new int[][]{branch.getItemIds(), branch.getStaffIds(), branch.getOffhandIds()})
				{
					for (int i = 0; ids != null && i < ids.length; i++)
					{
						max = Math.max(max, itemThresholdOverrides.getOrDefault(ids[i], 0));
					}
				}
			}
		}
		return max;
	}

	private void refreshTransports(long evaluationTimeMinutes, Set<Integer> blockedItems,
		Map<Integer, Set<Integer>> blockedOptionDests)
	{
		// Has to run on the client thread; every capture read below goes
		// through the source, which throws off-thread — this explicit check
		// makes the contract fail at the entry point rather than mid-capture.
		playerStateSource.checkOnClientThread();

		// Fairy ring staff/diary requirements are enforced by the eligibility snapshot.
		disableUnless(TransportType.FAIRY_RING,
			playerStateSource.varbit(VarbitID.FAIRY2_QUEENCURE_QUEST) > 39);
		disableUnless(TransportType.GNOME_GLIDER,
			QuestState.FINISHED.equals(getQuestState(Quest.THE_GRAND_TREE)));
		disableUnless(TransportType.MAGIC_MUSHTREE,
			QuestState.FINISHED.equals(getQuestState(Quest.BONE_VOYAGE)));
		disableUnless(TransportType.SPIRIT_TREE,
			QuestState.FINISHED.equals(getQuestState(Quest.TREE_GNOME_VILLAGE)));

		spiritTreeService.refreshAvailability(playerStateSource);

		// The policy snapshot is taken only now — after the disableUnless
		// derivations above — so the chain freezes the effective transport-type
		// enablement, not the raw config view.
		RoutingPolicy policy = new RoutingPolicy(enabledTypes, teleportationItemSetting,
			settings.bool(ConfigKey.USE_POH), settings.bool(ConfigKey.USE_POH_FAIRY_RING),
			settings.bool(ConfigKey.USE_POH_SPIRIT_TREE), settings.bool(ConfigKey.USE_POH_OBELISK),
			settings.get(ConfigKey.POH_NEXUS_PORTALS), settings.get(ConfigKey.POH_MOUNTED_ITEMS),
			settings.get(ConfigKey.POH_JEWELLERY_BOX_TIER), currencyThreshold, includeBankPath, blockedItems,
			blockedOptionDests);

		// All player state the checks below read is captured once per refresh in
		// an immutable snapshot, so no check can observe the game mid-refresh.
		RequirementContext context = RequirementContext.capture(playerStateSource, this,
			policy, evaluationTimeMinutes, Arrays.asList(allTransports), destinationRequirements(), itemStateService.bankItems(),
			unlocks, settings.get(ConfigKey.RESPAWN_POINT), leagueModeState, spiritTreeService.getAvailableSpiritTrees(),
			balloonLogBasketDestinations);
		eligibility = context.getEligibility();
		eligibilityStale = false;
		heldItems = eligibility.heldItems();

		requirements = new Requirements(context, policy, this);
		SailingFleet fleet = sailingFleet();
		// Without boats, the stored legs aren't loaded and the moorings aren't checked
		sailingTransports = fleet.boats().isEmpty() ? SailingTransports.NONE
			: SailingTransports.of(fleet, usableMoorings(), SeaFlags.of(getMap()).legs(),
				transport -> requirements.gates(transport) == RejectionReason.NONE);
		TransportAvailability.Builder withoutBank = new TransportAvailability.Builder(allTransports.length);
		TransportAvailability.Builder withBank = new TransportAvailability.Builder(allTransports.length);
		// Sailing, and teleporting to a boat: a shipwright's fee and a spell's runes are items like any transport's
		for (Transport transport : sailingTransports.all())
		{
			addUsable(transport, withoutBank, withBank);
		}
		for (Transport transport : allTransports)
		{
			// Fairy rings carry the staff rule as an injected item requirement
			// when the Lumbridge Elite diary is incomplete — the same wrapped
			// instance goes through every gate and into both availability
			// views, so downstream consumers share one identity.
			Transport offered = eligibility.wrapFairyRingStaff(transport);

			// The named gates run first; a transport failing any of them is
			// dropped before either item pool is consulted.
			if (requirements.gates(offered) == RejectionReason.NONE)
			{
				addUsable(offered, withoutBank, withBank);
			}
		}

		withoutBank.remapPohTransports();
		withBank.remapPohTransports();
		transportAvailabilities = List.of(withoutBank.build(), withBank.build());
	}

	private void addUsable(Transport transport, TransportAvailability.Builder withoutBank,
		TransportAvailability.Builder withBank)
	{
		if (eligibility.usable(transport, BankVisitState.CARRIED))
		{
			withoutBank.add(transport);
		}
		if (eligibility.usable(transport, BankVisitState.BANKED))
		{
			withBank.add(transport);
		}
	}

	public boolean avoidWilderness(int packedPosition, int packedNeighborPosition, boolean targetInWilderness)
	{
		return avoidWilderness
			&& !targetInWilderness
			&& !WildernessChecker.isInWilderness(packedPosition)
			&& WildernessChecker.isInWilderness(packedNeighborPosition);
	}

	/**
	 * League-mode neighbour gate: parallels {@link #avoidWilderness} but
	 * blocks crossing into the always-blocked Misthalin region. Always
	 * returns {@code false} on non-seasonal worlds so vanilla pathfinding is
	 * unaffected.
	 */
	public boolean avoidBlockedRegion(int packedPosition, int packedNeighborPosition, boolean targetInBlockedRegion)
	{
		if (!leagueModeState.snapshot().isSeasonal())
		{
			return false;
		}
		return !targetInBlockedRegion
			&& !leagueModeState.snapshot().isInBlockedRegion(packedPosition)
			&& leagueModeState.snapshot().isInBlockedRegion(packedNeighborPosition);
	}

	/**
	 * Whether any loaded transport lands on the given tile, or docking a boat does (a mooring's
	 * land tile, which is walkable as any transport's is), regardless of whether this account can use it.
	 */
	public boolean isTransportDestination(int packedPosition)
	{
		return transportDestinations.contains(packedPosition) || SailingMoorings.atLand(packedPosition) != null;
	}

	/**
	 * Why the player cannot use {@code transport} as of the last refresh, as a few words for the
	 * debug overlays, or null when they can without banking. Uses the quest, varbit and item state
	 * that refresh collected.
	 */
	public String explainUnavailable(Transport transport)
	{
		if (requirements == null)
		{
			return null;
		}
		Transport offered = eligibility.wrapFairyRingStaff(transport);
		RejectionReason reason = requirements.gates(offered);
		if (reason != RejectionReason.NONE)
		{
			return reason.name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
		}
		if (eligibility.usable(offered, BankVisitState.CARRIED))
		{
			return null;
		}
		return eligibility.usable(offered, BankVisitState.BANKED) ? "items in the bank" : "missing items";
	}

	/** Every teleport usable from anywhere, including those the player cannot currently use. */
	public Transport[] getAllTeleports()
	{
		return allTeleports;
	}

	@Override
	public QuestState getQuestState(Quest quest)
	{
		return playerStateSource.questState(quest);
	}

	/** Whether any requirement of this kind fails; the test twin overrides this to bypass player state. */
	@Override
	public boolean varChecks(Collection<VarRequirement> requirements,
		Map<Integer, Integer> values, long evaluationTimeMinutes,
		VarRequirement.VarType kind)
	{
		for (VarRequirement varRequirement : requirements)
		{
			if (varRequirement.getVarType() == kind && !varRequirement.check(values, evaluationTimeMinutes))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The transport eligibility snapshot captured at refresh time. When it is missing or
	 * stale (a container change called {@link #invalidateEligibility()}) it is rebuilt,
	 * but only on the client thread — off it the existing (possibly stale or null)
	 * snapshot is returned, so callers must null-guard. Client-thread readers only;
	 * never call from the pathfinder thread.
	 */
	public TransportEligibility getEligibility()
	{
		if ((eligibility == null || eligibilityStale)
			&& playerStateSource.isOnClientThread())
		{
			eligibility = TransportEligibility.collect(playerStateSource, itemStateService.bankItems(),
				teleportationItemSetting, currencyThreshold,
				includeBankPath, unlocks, balloonLogBasketDestinations);
			eligibilityStale = false;
			heldItems = eligibility.heldItems();
		}
		return eligibility;
	}

	/**
	 * Marks the eligibility snapshot stale; the next client-thread {@link #getEligibility()}
	 * call rebuilds it. Called when a bank/inventory/equipment container change arrives;
	 * refreshTransports also rebuilds it directly.
	 */
	public void invalidateEligibility()
	{
		eligibilityStale = true;
	}

}
