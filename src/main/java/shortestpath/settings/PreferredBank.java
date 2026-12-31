package shortestpath.settings;

import lombok.*;

/**
 * The bank a player prefers when a route banks: the few banks a teleport lands
 * beside, so they cost about the same to reach. Each names its {@code bank.tsv}
 * Info, so every tile of that bank is preferred.
 */
@Getter
@RequiredArgsConstructor
public enum PreferredBank
{
	NONE("None"),
	CASTLE_WARS("Castle Wars"),
	CRAFTING_GUILD("Crafting Guild"),
	DEEPFIN_POINT("Deepfin Point"),
	FARMING_GUILD("Farming Guild"),
	HALLOWED_SEPULCHRE("Hallowed Sepulchre"),
	SEERS_VILLAGE("Seers' Village"),
	SHANTAY_PASS("Shantay Pass"),
	;

	private final String bankName;

	@Override
	public String toString()
	{
		return bankName;
	}
}
