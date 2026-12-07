package shortestpath.settings;

import lombok.RequiredArgsConstructor;

/**
 * Where the player respawns. Respawn transport rows end their display info with
 * ": " and the point's name, e.g. {@code Respawn Teleport: Ferox Enclave}.
 */
@RequiredArgsConstructor
public enum RespawnPoint
{
	LUMBRIDGE("Lumbridge"),
	FALADOR("Falador"),
	CAMELOT("Camelot"),
	EDGEVILLE("Edgeville"),
	PRIFDDINAS("Prifddinas"),
	FEROX_ENCLAVE("Ferox Enclave"),
	KOUREND_CASTLE("Kourend Castle"),
	CIVITAS_ILLA_FORTIS("Civitas illa Fortis"),
	;

	private final String pointName;

	@Override
	public String toString()
	{
		return pointName;
	}
}
