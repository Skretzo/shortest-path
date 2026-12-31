package shortestpath.requirement.model;

import lombok.*;

/**
 * The type of comparison to perform when checking a variable requirement.
 */
@Getter
@RequiredArgsConstructor
public enum VarCheckType
{
	BIT_SET("&"),
	COOLDOWN_MINUTES("@"),
	EQUAL("="),
	GREATER(">"),
	SMALLER("<");

	private final String code;
}
