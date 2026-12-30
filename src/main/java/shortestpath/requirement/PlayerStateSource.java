package shortestpath.requirement;

import java.util.*;
import net.runelite.api.*;
import net.runelite.api.coords.WorldPoint;
import net.runelite.api.gameval.DBTableID;
import shortestpath.requirement.model.*;
import net.runelite.api.widgets.WidgetModalMode;
import shortestpath.items.OwnedItems;
import lombok.AllArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * The player-state reads the requirement capture path performs. Capture takes
 * the source as a parameter, so tests can override it with fixed values. Every read corresponds 1:1 to a call the
 * refresh path used to make on the client: login state, varbits and
 * varplayers, boosted and real skill levels, total and combat level, quest
 * state, the quest-points database maximum, the local player's world
 * location, modal-widget state, inventory/worn item containers, rune-pouch
 * contents and the league world type.
 *
 * <p>Thread contract: capture reads are only valid on the client thread.
 * Every state getter is expected to call {@link #checkOnClientThread()}
 * first and throw {@link IllegalStateException} off the client thread — an
 * off-thread capture previously raced the client and silently skipped the
 * refresh, so it now fails loudly instead. {@link #isOnClientThread()} is
 * the non-throwing predicate for callers that may legitimately run off the
 * client thread and need a stale-read envelope instead of a crash.
 */
@AllArgsConstructor
@Slf4j
public class PlayerStateSource
{
	// [proc,get_music_varp](int)(int): takes a one-based MUSICMULTI index, returns that varp's current value.
	public static final int GET_MUSIC_VARP = 7305;

	private final Client client;

	private Client client()
	{
		checkOnClientThread();
		return client;
	}

	private int dbInt(int row, int column, int tuple)
	{
		return (Integer) client.getDBTableField(row, column, tuple)[0];
	}

	public GameState gameState()
	{
		return client().getGameState();
	}

	public Object[] dbTableField(int row, int column, int tuple)
	{
		return client.getDBTableField(row, column, tuple);
	}

	public int varbit(int varbitId)
	{
		return client().getVarbitValue(varbitId);
	}

	public int varp(int varpId)
	{
		return client().getVarpValue(varpId);
	}

	public int boostedSkillLevel(Skill skill)
	{
		return client().getBoostedSkillLevel(skill);
	}

	public int realSkillLevel(Skill skill)
	{
		return client().getRealSkillLevel(skill);
	}

	public int totalLevel()
	{
		return client().getTotalLevel();
	}

	/** The player's combat level, derived from the real skill levels. */
	public int combatLevel()
	{
		return computeCombatLevel(
			realSkillLevel(Skill.ATTACK),
			realSkillLevel(Skill.STRENGTH),
			realSkillLevel(Skill.DEFENCE),
			realSkillLevel(Skill.HITPOINTS),
			realSkillLevel(Skill.MAGIC),
			realSkillLevel(Skill.RANGED),
			realSkillLevel(Skill.PRAYER));
	}

	public QuestState questState(Quest quest)
	{
		return quest.getState(client());
	}

	public MusicTracks musicTracks()
	{
		checkOnClientThread();
		int unlocked = 0;
		int required = 0;
		List<String> lockedTracks = new ArrayList<>();
		Map<Integer, Integer> varpValues = new HashMap<>();
		for (int row : client.getDBTableRows(DBTableID.Music.ID))
		{
			// Holiday is an event ID; -1 means the track is not tied to a holiday.
			if (dbInt(row, DBTableID.Music.COL_RELEASE_TYPE, 0) == 0 ||
				dbInt(row, DBTableID.Music.COL_HIDDEN, 0) != 0 ||
				dbInt(row, DBTableID.Music.COL_HOLIDAY, 0) != -1)
			{
				continue;
			}
			required++;
			if (dbInt(row, DBTableID.Music.COL_AUTOMATIC_UNLOCK, 0) != 0)
			{
				unlocked++;
				continue;
			}
			// One-based MUSICMULTI index, passed to get_music_varp
			int varpIndex = dbInt(row, DBTableID.Music.COL_VARIABLE, 0);
			int bit = dbInt(row, DBTableID.Music.COL_VARIABLE, 1);
			boolean isUnlocked = false;
			if (varpIndex >= 1 && bit >= 0 && bit < Integer.SIZE)
			{
				int varpValue = varpValues.computeIfAbsent(varpIndex, index ->
				{
					client.runScript(GET_MUSIC_VARP, index);
					return client.getIntStack()[0];
				});
				isUnlocked = (varpValue & (1 << bit)) != 0;
			}
			if (isUnlocked)
			{
				unlocked++;
			}
			else if (log.isDebugEnabled())
			{
				Object[] name = client.getDBTableField(row, DBTableID.Music.COL_DISPLAYNAME, 0);
				lockedTracks.add(name.length > 0 ? String.valueOf(name[0]) : "row " + row);
			}
		}
		log.debug("Music cape: {} required tracks locked ({} unlocked / {} required): {}",
			required - unlocked, unlocked, required, lockedTracks);
		if (required == 0)
		{
			log.debug("Music cape: no required track data available; teleport remains unavailable");
			required = SkillLevels.MAX_LEVEL;
		}
		return new MusicTracks(unlocked, required);
	}

	public int maximumQuestPoints()
	{
		return client().getDBTableRows(DBTableID.Quest.ID).stream()
			.filter(row -> dbInt(row, DBTableID.Quest.COL_RELEASE_TYPE, 0) != 0)
			.mapToInt(row -> dbInt(row, DBTableID.Quest.COL_QUESTPOINTS_OVERRIDE, 0))
			.sum();
	}

	public WorldPoint localPlayerWorldLocation()
	{
		Player localPlayer = client().getLocalPlayer();
		return localPlayer == null ? null : localPlayer.getWorldLocation();
	}

	public boolean modalWidgetOpen()
	{
		return modalWidgetOpen(client());
	}

	/**
	 * Whether a modal widget is currently open. Varbit updates are not
	 * transmitted while one is, so {@code FARMING_TRANSMIT_*} reads return
	 * whatever was last received — which can be the value of the other patch
	 * sharing the region-scoped slot. Callers must skip sampling while this
	 * returns true rather than record a cross-contaminated value.
	 * (Same guard as FarmingTracker.updateData.)
	 */
	public static boolean modalWidgetOpen(Client client)
	{
		HashTable<WidgetNode> componentTable = client.getComponentTable();
		if (componentTable == null)
		{
			return false;
		}
		for (WidgetNode widgetNode : componentTable)
		{
			if (widgetNode.getModalMode() != WidgetModalMode.NON_MODAL)
			{
				return true;
			}
		}
		return false;
	}

	public ItemContainer itemContainer(int inventoryId)
	{
		return client().getItemContainer(inventoryId);
	}

	public Map<Integer, Integer> runePouchContents()
	{
		return OwnedItems.runePouchContents(client());
	}

	public void addRunePouchContents(Map<Integer, Integer> owned)
	{
		OwnedItems.addRunePouchContents(client(), owned);
	}

	public EnumSet<WorldType> worldType()
	{
		return client().getWorldType();
	}

	public void checkOnClientThread()
	{
		if (!isOnClientThread())
		{
			throw new IllegalStateException(
				"Player-state reads must run on the client thread; route the caller through the client thread");
		}
	}

	public boolean isOnClientThread()
	{
		return Thread.currentThread().equals(client.getClientThread());
	}

	/**
	 * Pure combat-level formula, shared by every source implementation.
	 */
	public static int computeCombatLevel(int attack, int strength, int defence, int hitpoints, int magic, int ranged, int prayer)
	{
		// Integer division is intentional here — it matches the OSRS floor(x/2) steps in the formula.
		double base = 0.25 * (defence + hitpoints + Math.floorDiv(prayer, 2));
		double melee = (13 * (attack + strength)) / 40.0;
		double range = (13 * (3 * Math.floorDiv(ranged, 2))) / 40.0;
		double mage = (13 * (3 * Math.floorDiv(magic, 2))) / 40.0;
		return (int) Math.floor(base + Math.max(Math.max(melee, range), Math.max(melee, mage)));
	}
}
