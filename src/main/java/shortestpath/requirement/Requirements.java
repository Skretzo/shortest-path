package shortestpath.requirement;

import com.google.common.primitives.Ints;
import java.util.*;

import lombok.RequiredArgsConstructor;
import net.runelite.api.*;
import net.runelite.api.gameval.ItemID;
import net.runelite.api.gameval.VarbitID;

import shortestpath.settings.TeleportItemCheck;
import shortestpath.WorldPointUtil;
import shortestpath.leagues.*;
import shortestpath.pathfinder.BankVisitState;
import shortestpath.poh.PohService;
import shortestpath.requirement.model.*;
import shortestpath.transport.*;

/**
 * The ordered gate chain deciding which transports can run this refresh.
 * Each named gate answers one rejection question and returns its
 * {@link RejectionReason}; {@link #check} evaluates them in the fixed order
 * below and returns the first non-{@code NONE} verdict, so the chain is the
 * single definition of transport admissibility. A transport passing every
 * gate is offered to the eligibility pools.
 *
 * <p>Boundary rule: facts the game or the config declares about the player —
 * skill levels, quest states, var values, owned items, declared unlocks,
 * respawn, sailing and league state, planted spirit trees — are read from
 * the {@link RequirementContext} snapshot captured once per refresh. Routing
 * policy — transport-type enablement, POH toggles, the teleportation-item
 * mode, jewellery-box tier and mounted items — is read from the immutable
 * {@link RoutingPolicy} snapshot taken at the same moment. Gates reach the
 * overridable quest/var seams through {@link RequirementHooks} and never
 * consult {@code PathfinderConfig} or the {@code Client} directly; client
 * state is only read while the context snapshot is built.
 *
 * <p>One instance is created per refresh, bound to that refresh's context
 * and policy, so a verdict can never mix facts from different refreshes.
 */
@RequiredArgsConstructor
public final class Requirements
{
	/**
	 * Item ids that only exist on Deadman Mode worlds ({@code WorldType.DEADMAN}).
	 * Transports requiring them are filtered out on every other world type,
	 * regardless of the teleportation-item settings.
	 */
	private static final Set<Integer> DEADMAN_ONLY_ITEM_IDS = Set.of(
		ItemID.MAGIC_ROCK_OF_FAIRIES);

	private final RequirementContext context;
	private final RoutingPolicy policy;
	private final RequirementHooks hooks;

	/**
	 * Whether the bank-destination requirement set is satisfied by this
	 * refresh's snapshot — the bank-side counterpart of {@link #check(Transport)}.
	 */
	public boolean satisfied(DestinationRequirements requirements)
	{
		return check(requirements) == RejectionReason.NONE;
	}

	/**
	 * Evaluates the gates in their fixed order and returns the first
	 * rejection, or {@link RejectionReason#NONE} when every gate passes.
	 * The order is part of the contract — later gates assume the earlier
	 * ones passed. The composite is two halves: {@link #gates} runs the
	 * named requirement gates, then the eligibility snapshot's item pools
	 * decide last.
	 */
	RejectionReason check(Transport transport)
	{
		RejectionReason reason = gates(transport);
		// The item OR-lists evaluate against the context's item pools; the
		// transport is rejected only when neither path state can satisfy them.
		TransportEligibility eligibility = context.getEligibility();
		return reason == RejectionReason.NONE && !eligibility.usable(transport, BankVisitState.CARRIED)
			&& !eligibility.usable(transport, BankVisitState.BANKED) ? RejectionReason.ITEM_REQUIREMENT : reason;
	}

	/**
	 * The named requirement gates — every gate before the item-pool
	 * evaluation — in the same fixed order {@link #check} applies.
	 * {@code refreshTransports} calls this directly (it lives in another
	 * package, hence {@code public}) so the two item pools can each be
	 * evaluated once by the loop itself; a non-{@code NONE} verdict skips
	 * the transport before any pool is consulted.
	 */
	public RejectionReason gates(Transport transport)
	{
		TransportType type = transport.getType();
		// Sailing: suppress teleports while the player is aboard a boat.
		// We don't model sailing navigation, so teleporting away mid-ocean would produce
		// confusing suggestions. Pathfinding resumes normally after disembarking.
		if (context.isOnSailingBoat() && type.isTeleport())
		{
			return RejectionReason.SAILING;
		}
		// Master POH gate - if POH is disabled, reject all POH transports
		boolean poh = PohService.isInsidePoh(transport.getOrigin()) || PohService.isInsidePoh(transport.getDestination());
		if (poh && !policy.usePoh())
		{
			return RejectionReason.POH_DISABLED;
		}
		// League region gate: in seasonal mode, drop transports that touch the
		// always-blocked region or a region the player has not unlocked.
		if (!isTransportRegionAllowed(transport))
		{
			return RejectionReason.LEAGUE_REGION;
		}
		if (!policy.isTransportTypeEnabled(type))
		{
			return RejectionReason.TYPE_DISABLED;
		}
		if (poh && !PohService.variantEnabled(transport, policy.usePohFairyRing(),
			policy.usePohSpiritTree(), policy.usePohObelisk(), policy.enabledPohNexusPortals()))
		{
			return RejectionReason.POH_VARIANT;
		}
		RejectionReason item = teleportationItem(transport);
		if (item != RejectionReason.NONE)
		{
			return item;
		}
		// Respawn rows are gated on the respawn point in config: not every respawn
		// is exposed to the client (Prifddinas and Ferox Enclave are not), so only
		// the rows whose display info ends with that point's name are usable
		if ((transport.hasDisplayInfo("Respawn") || transport.hasDisplayInfo("Ring of returning:"))
			&& !transport.getDisplayInfo().endsWith(": " + context.getRespawnPoint()))
		{
			return RejectionReason.RESPAWN_DECLARED;
		}
		// Pure-unlock requirements are gated on the declared unlock set here,
		// ahead of the item evaluation in the eligibility snapshot — teleportation-item
		// modes can skip that evaluation entirely and must still honour the gate
		if (!checkUnlockGates(transport))
		{
			return RejectionReason.UNLOCK_GATE;
		}
		if (type == TransportType.TELEPORTATION_BOX && !PohService.jewelleryBoxSatisfied(
			policy.pohJewelleryBoxTier(), policy.enabledPohMountedItems(), transport))
		{
			return RejectionReason.JEWELLERY_BOX_TIER;
		}
		// Declared unlocks, world and configuration gates hold even when Everything counts
		RejectionReason access = policy.teleportItems().getCheck() == TeleportItemCheck.EVERYTHING
			&& TeleportRestriction.isItemTeleportType(type)
			? houseLocation(transport.getVarRequirements())
			: access(transport.getSkillLevels(), transport.getQuests(), transport.getVarRequirements());
		if (access != RejectionReason.NONE)
		{
			return access;
		}
		return (type == TransportType.SPIRIT_TREE || type == TransportType.SEASONAL_TRANSPORTS || type.isItemTeleport())
			&& (isUnavailablePlantedSpiritTree(transport.getOrigin())
			|| isUnavailablePlantedSpiritTree(transport.getDestination()))
			? RejectionReason.PLANTED_SPIRIT_TREE : RejectionReason.NONE;
	}

	/**
	 * Bank-destination admissibility: a {@link DestinationRequirements} is
	 * satisfied when its skill, quest, varbit and varplayer sets pass the
	 * same checks the transport gates above run. An empty requirement is
	 * always satisfied.
	 *
	 * <p>Bank evaluation intentionally reads this refresh's captured
	 * context values and routes through the shared overridable hooks
	 * ({@link RequirementHooks#varChecks} dispatched per var kind,
	 * the quest map the {@link RequirementHooks#getQuestState} hook feeds)
	 * instead of querying the client per tile as it used to. A bank tile and
	 * a transport can therefore never disagree about the same requirement
	 * inside one refresh, and test bypasses cover bank requirements too.
	 */
	RejectionReason check(DestinationRequirements requirements)
	{
		return requirements == null ? RejectionReason.NONE : access(requirements.getSkillLevels(),
			requirements.getQuests(), requirements.getVarRequirements());
	}

	// The gates transports and destinations share, in their fixed order
	private RejectionReason access(SkillLevels skills, Set<Quest> quests,
		Set<VarRequirement> vars)
	{
		// In leagues some skills are disabled so the max total level is lower than
		// the standard maximum. Holding the item (e.g. Max cape) already proves the
		// player is maxed for the available skills, so skip the total-level check.
		RejectionReason reason = context.getBoostedSkillLevelsAndMore().missingRequirement(skills,
			context.getLeagueModeSnapshot().isSeasonal(), context.getCurrentMaxQuestPoints(),
			context.getCurrentMaxMusicTracks());
		if (reason != RejectionReason.NONE)
		{
			return reason;
		}
		for (Quest quest : quests)
		{
			if (context.getQuestStates().get(quest) != QuestState.FINISHED)
			{
				return RejectionReason.QUEST;
			}
		}
		if (varbitsMissing(vars))
		{
			return RejectionReason.VARBIT;
		}
		return hooks.varChecks(vars, context.getVarPlayerValues(),
			context.getEvaluationTimeMinutes(), VarRequirement.VarType.VARPLAYER)
			? RejectionReason.VARPLAYER : RejectionReason.NONE;
	}

	private boolean varbitsMissing(Set<VarRequirement> vars)
	{
		return hooks.varChecks(vars, context.getVarbitValues(),
			context.getEvaluationTimeMinutes(), VarRequirement.VarType.VARBIT);
	}

	// The house location is where a house teleport lands, not something to unlock
	private RejectionReason houseLocation(Set<VarRequirement> vars)
	{
		return vars.stream().anyMatch(v -> v.getId() == VarbitID.POH_HOUSE_LOCATION) && varbitsMissing(vars)
			? RejectionReason.VARBIT : RejectionReason.NONE;
	}

	/**
	 * Whether both endpoints of the supplied transport are in unlocked
	 * regions for the current league state. Always-unlocked tiles
	 * (NEUTRAL, Varlamore, Karamja) pass through unchanged on any world.
	 *
	 * <p>If the transport declares a {@link Transport#getRegionOverride()
	 * region override}, it replaces the chunk-classifier result for the
	 * destination endpoint. Used for shortcuts whose destination chunk
	 * sits in a different region than the wiki classifies the shortcut
	 * under (e.g. Trollheim Wilderness climb — destination chunk is
	 * Wilderness, but the shortcut is wiki-listed as Asgarnia).
	 */
	private boolean isTransportRegionAllowed(Transport transport)
	{
		LeagueModeSnapshot leagueMode = context.getLeagueModeSnapshot();
		LeagueRegion override = transport.getRegionOverride();
		return !leagueMode.isSeasonal()
			|| leagueMode.isUnlocked(LeagueRegionChecker.getRegion(transport.getOrigin()))
			&& leagueMode.isUnlocked(override != null ? override : LeagueRegionChecker.getRegion(transport.getDestination()));
	}

	// Handle special cases for teleportation items and seasonal transports
	private RejectionReason teleportationItem(Transport transport)
	{
		TransportType type = transport.getType();
		boolean itemTeleport = TeleportRestriction.isItemTeleportType(type);
		LeagueModeSnapshot leagueMode = context.getLeagueModeSnapshot();
		// Seasonal transports only exist on seasonal worlds; a lingering config
		// toggle must not leak them into normal worlds.
		if (type == TransportType.SEASONAL_TRANSPORTS && !leagueMode.isSeasonal())
		{
			return RejectionReason.SEASONAL_WORLD;
		}

		TransportItems items = transport.getItemRequirements();
		// Mode-locked items (e.g. the Deadman-only Trinket of fairies) can never
		// be obtained on other world types, even when the ALL/UNLOCKED settings
		// bypass the inventory check.
		if (itemTeleport && items != null && !leagueMode.isDeadman() && requiresModeLockedItem(items))
		{
			return RejectionReason.DEADMAN_ITEM;
		}

		// Player-declared per-item restrictions drop the transport from the
		// candidate set: the modes below can bypass item evaluation entirely,
		// so the restriction gate runs here, before eligibility is consulted.
		// The injected fairy-staff requirement is player-restrictable like an
		// item teleport's own items: a bare blocked id covering every
		// Dramen/Lunar staff variant disables the ring.
		if ((itemTeleport || type == TransportType.FAIRY_RING) && items != null
			&& !items.survivesBlockedItems(policy.blockedItemIds()))
		{
			return RejectionReason.BLOCKED_ITEM;
		}
		if (!itemTeleport)
		{
			return RejectionReason.NONE;
		}

		// Destination-scoped option restrictions: a rep@dest block kills the
		// transport only when every satisfying branch resolves to the blocked
		// destination — a sibling option of the same family, a cross-family
		// branch and a non-family item all keep it routable.
		if (items != null && !policy.blockedOptionDests().isEmpty()
			&& !items.survivesOptionBlocks(transport.getDestination(),
				TeleportRestriction.representativeIndex(), policy.blockedOptionDests()))
		{
			return RejectionReason.BLOCKED_ITEM;
		}

		// Bypass and item evaluation pass this gate; the eligibility snapshot
		// selects the item pool at the end of check.
		return policy.teleportItems().allows(transport.isConsumable())
			? RejectionReason.NONE
			: RejectionReason.TELEPORT_MODE;
	}

	/**
	 * Gates transports carrying a pure-unlock item requirement (every OR branch
	 * of the requirement is an unlock token) on the declared unlock set. Item
	 * pools can never satisfy such a requirement, and item evaluation is not the
	 * only path a transport can take to be counted usable — teleportation-item
	 * modes skip it entirely — so the gate is checked here for every transport.
	 */
	private boolean checkUnlockGates(Transport transport)
	{
		Set<Unlock> unlocks = context.getUnlocks();
		// The POH Honour teleportation box has no Items column to carry the
		// unlock term, so it is gated here by its display info, the same
		// singleton pattern as the respawn gate.
		if (transport.getType() == TransportType.TELEPORTATION_BOX
			&& transport.hasDisplayInfo("Honour")
			&& !unlocks.contains(Unlock.XERICS_HONOUR))
		{
			return false;
		}
		if (transport.getItemRequirements() == null)
		{
			return true;
		}
		// A plain loop: every refresh runs this for each transport, and few have a pure unlock
		for (ItemRequirement requirement : transport.getItemRequirements().getRequirements())
		{
			if (requirement.isPureUnlock()
				&& requirement.getBranches().stream().noneMatch(branch -> unlocks.contains(branch.getUnlock())))
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * Whether the tile is a planted spirit-tree patch whose tree the player
	 * cannot currently use: {@code false} when the tile is not a patch at
	 * all, {@code true} when no availability observation exists yet (the
	 * unresolved case) or when the patch is absent from the available set.
	 * Callers negate this to get "allowed".
	 */
	private boolean isUnavailablePlantedSpiritTree(int tile)
	{
		String treeName = SpiritTreePatches.patchNameForTile(
			WorldPointUtil.unpackWorldX(tile), WorldPointUtil.unpackWorldY(tile));
		return treeName != null
			&& (context.getAvailableSpiritTrees() == null || !context.getAvailableSpiritTrees().contains(treeName));
	}

	/**
	 * Whether the transport has an item requirement that can only be satisfied
	 * by mode-locked items — every alternative in some requirement branch is in
	 * {@link #DEADMAN_ONLY_ITEM_IDS}. A branch that also lists a normal item keeps
	 * the transport usable on every world.
	 */
	private static boolean requiresModeLockedItem(TransportItems items)
	{
		return items.getRequirements().stream().flatMap(requirement -> requirement.getBranches().stream())
			.map(ItemRequirement.Branch::getItemIds)
			.anyMatch(ids -> ids != null && ids.length > 0 && DEADMAN_ONLY_ITEM_IDS.containsAll(Ints.asList(ids)));
	}
}
