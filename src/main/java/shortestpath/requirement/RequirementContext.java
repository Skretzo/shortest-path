package shortestpath.requirement;

import java.util.*;
import lombok.*;
import net.runelite.api.*;
import net.runelite.api.gameval.*;
import shortestpath.leagues.*;
import shortestpath.requirement.model.*;
import shortestpath.settings.RespawnPoint;
import shortestpath.transport.Transport;

/**
 * Immutable snapshot of every fact the requirement checks need about the player,
 * captured once per refresh on the client thread. What goes in here is state the
 * game or config asserts about the player: boosted skill levels (with total,
 * combat and quest points in the trailing indices, the same layout
 * {@code PathfinderConfig} fills), quest states, varbit and varplayer values, the
 * owned-item pools inside {@link TransportEligibility} (carried, bank-path, bank,
 * banked rune pouch and the fairy-ring staff rule), declared unlocks, the
 * respawn declaration, sailing-boat state, a frozen league-mode snapshot and
 * the planted spirit trees observed so far.
 *
 * <p>User routing policy stays out of the snapshot and is applied by the
 * settings filter instead: transport-type enablement, POH toggles, the
 * teleportation-item mode and the currency threshold. The blocked-item
 * restrictions are policy too — they say which items the user refuses to
 * route through, not what the player owns — so they never enter the snapshot.
 *
 * <p>{@link #capture} is the single entry point: it reads the player only
 * through a {@link PlayerStateSource} (whose getters throw off the client
 * thread) and quest states only through the {@link RequirementHooks} seam so
 * test overrides keep feeding the snapshot. Called from
 * {@code PathfinderConfig.refreshTransports} after
 * {@code refreshSpiritTreeAvailability()} has settled the planted-tree set, so
 * the whole refresh shares one consistent view of the player.
 */
@Getter
@AllArgsConstructor(access = AccessLevel.PACKAGE)
public final class RequirementContext
{
	private final long evaluationTimeMinutes;
	private final SkillLevels boostedSkillLevelsAndMore;
	private final int currentMaxQuestPoints;
	private final int currentMaxMusicTracks;
	private final Map<Quest, QuestState> questStates;
	private final Map<Integer, Integer> varbitValues;
	private final Map<Integer, Integer> varPlayerValues;
	private final TransportEligibility eligibility;
	private final Set<Unlock> unlocks;
	private final RespawnPoint respawnPoint;
	private final boolean isOnSailingBoat;
	/**
	 * The league facts frozen at capture time. Retaining a
	 * {@link LeagueModeSnapshot} rather than the live {@link LeagueModeState}
	 * keeps this context from tracking a later refresh's in-place writes.
	 */
	private final LeagueModeSnapshot leagueModeSnapshot;
	private final Set<String> availableSpiritTrees;

	/**
	 * Captures the immutable snapshot the requirement checks read this
	 * refresh. All player-state reads go through {@code source} (loud off the
	 * client thread) and quest states go through {@code hooks} so the
	 * protected override seam keeps feeding the snapshot. Declared var and
	 * quest ids from both the transports and the destination requirements
	 * (banks and moorings, which no transport declares) land in the same maps — a var or quest missing from them fails closed when the
	 * shared evaluator looks it up. {@code balloonLogBasketDestinations}
	 * forwards the packed destinations of the balloon routes whose log basket
	 * the player declared stocked into the eligibility snapshot.
	 */
	public static RequirementContext capture(
		PlayerStateSource source,
		RequirementHooks hooks,
		RoutingPolicy policy,
		long evaluationTimeMinutes,
		Collection<Transport> transports,
		Collection<DestinationRequirements> destinationRequirements,
		Map<Integer, Integer> bank,
		Set<Unlock> unlocks,
		RespawnPoint respawnPoint,
		LeagueModeState leagueModeState,
		Set<String> availableSpiritTrees,
		Set<Integer> balloonLogBasketDestinations)
	{
		int[] levels = new int[SkillLevels.LENGTH];
		for (Skill skill : Skill.values())
		{
			levels[skill.ordinal()] = source.boostedSkillLevel(skill);
		}
		// The Herblore transport requirement (Mastering Mixology) checks the base level.
		levels[Skill.HERBLORE.ordinal()] = source.realSkillLevel(Skill.HERBLORE);
		levels[SkillLevels.TOTAL_LEVEL_INDEX] = source.totalLevel();
		levels[SkillLevels.COMBAT_LEVEL_INDEX] = source.combatLevel();
		levels[SkillLevels.QUEST_POINTS_INDEX] = source.varp(VarPlayerID.QP);
		MusicTracks music = source.musicTracks();
		levels[SkillLevels.MUSIC_TRACKS_INDEX] = music.getUnlocked();

		// Banks and moorings can carry quest and var ids that no transport
		// declares; they must land in the same snapshot, because a var or
		// quest missing from these maps fails closed when the shared
		// evaluator looks it up.
		Set<Quest> quests = EnumSet.noneOf(Quest.class);
		Set<VarRequirement> vars = new HashSet<>();
		for (Transport transport : transports)
		{
			quests.addAll(transport.getQuests());
			vars.addAll(transport.getVarRequirements());
		}
		for (DestinationRequirements requirements : destinationRequirements)
		{
			quests.addAll(requirements.getQuests());
			vars.addAll(requirements.getVarRequirements());
		}
		Map<Quest, QuestState> questStates = new HashMap<>();
		for (Quest quest : quests)
		{
			try
			{
				questStates.computeIfAbsent(quest, hooks::getQuestState);
			}
			catch (NullPointerException ignored)
			{
				// A quest the hook cannot answer fails closed, as one it answers with null does.
				// Any other exception should fail the refresh
			}
		}
		Map<Integer, Integer> varbits = new HashMap<>();
		Map<Integer, Integer> varPlayers = new HashMap<>();
		for (VarRequirement var : vars)
		{
			if (var.isVarbit())
			{
				varbits.put(var.getId(), source.varbit(var.getId()));
			}
			else
			{
				varPlayers.put(var.getId(), source.varp(var.getId()));
			}
		}
		return new RequirementContext(evaluationTimeMinutes, SkillLevels.of(levels), source.maximumQuestPoints(),
			music.getRequired(), Map.copyOf(questStates), Map.copyOf(varbits), Map.copyOf(varPlayers),
			TransportEligibility.collect(source, bank, policy.teleportationItemSetting(), policy.currencyThreshold(),
				policy.includeBankPath(), unlocks, balloonLogBasketDestinations),
			Set.copyOf(unlocks), respawnPoint, source.varbit(VarbitID.SAILING_BOARDED_BOAT) != 0,
			leagueModeState.snapshot(), availableSpiritTrees == null ? null : Set.copyOf(availableSpiritTrees));
	}
}
