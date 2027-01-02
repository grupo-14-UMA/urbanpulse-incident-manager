package es.uma.urbanpulse.context.incident;

public enum ContextStatus {

	/** The nearby elements are there and the weather is being requested. */
	PENDING,
	/** The nearby elements are there, and the weather could not be obtained. */
	PARTIAL,
	COMPLETE

}
