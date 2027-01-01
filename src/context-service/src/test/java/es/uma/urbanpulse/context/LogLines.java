package es.uma.urbanpulse.context;

import java.util.List;

import org.springframework.boot.test.system.CapturedOutput;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Reads the captured console output as the service's ECS JSON log lines. */
public final class LogLines {

	private static final JsonMapper JSON = JsonMapper.builder().build();

	private LogLines() {
	}

	public static List<JsonNode> all(CapturedOutput output) {
		return output.getAll()
			.lines()
			.filter(line -> line.startsWith("{"))
			.map(JSON::readTree)
			.toList();
	}

	public static List<JsonNode> withMessage(CapturedOutput output, String message) {
		return all(output).stream()
			.filter(line -> message.equals(line.path("message").asString()))
			.toList();
	}

	public static String level(JsonNode line) {
		return line.path("log").path("level").asString();
	}

}
