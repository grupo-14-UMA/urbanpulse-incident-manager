package es.uma.urbanpulse.context.incident;

public enum ContextStatus {

	/** Nothing is computed yet. */
	PENDING,
	/** The nearby elements are there but the weather is missing. */
	PARTIAL,
	COMPLETE

}
