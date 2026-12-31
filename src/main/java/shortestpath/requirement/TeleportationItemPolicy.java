package shortestpath.requirement;

import lombok.Value;
import shortestpath.settings.TeleportItemCheck;
import shortestpath.settings.TeleportItemFilter;

/**
 * The teleport item settings as routing reads them, shared by the requirement chain
 * ({@link Requirements#check}) and the eligibility snapshot
 * ({@link TransportEligibility#usable}): which kinds the inventory and the bank may
 * supply, and what an item must pass to be used. The bank never
 * supplies more than the inventory may.
 */
@Value
public class TeleportationItemPolicy
{
	/** No item teleport is allowed. */
	public static final TeleportationItemPolicy NONE =
		new TeleportationItemPolicy(TeleportItemFilter.NONE, TeleportItemFilter.NONE, TeleportItemCheck.CARRIED);

	TeleportItemFilter inventory, bank;
	TeleportItemCheck check;

	public TeleportationItemPolicy(TeleportItemFilter inventory, TeleportItemFilter bank, TeleportItemCheck check)
	{
		this.inventory = inventory;
		this.bank = bank.compareTo(inventory) < 0 ? bank : inventory;
		this.check = check;
	}

	/** Whether an item teleport of this kind is allowed at all. */
	public boolean allows(boolean consumable)
	{
		return inventory.allows(consumable);
	}

	/** Whether routes may visit a bank for transports, and bank items count after it. */
	public boolean usesBank()
	{
		return bank != TeleportItemFilter.NONE;
	}
}
