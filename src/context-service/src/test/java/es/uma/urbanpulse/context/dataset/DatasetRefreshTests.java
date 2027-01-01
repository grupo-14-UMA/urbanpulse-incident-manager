package es.uma.urbanpulse.context.dataset;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import com.sun.net.httpserver.HttpServer;

import es.uma.urbanpulse.context.IntegrationTest;
import io.micrometer.core.instrument.MeterRegistry;

@IntegrationTest
class DatasetRefreshTests {

	private static final String CLOTHES = "Contenedores de ropa usada";
	private static final String CUTS = "Cortes de tráfico";

	private static final ZoneId MADRID = ZoneId.of("Europe/Madrid");

	private record Reply(int status, String body) {
	}

	private final Map<String, Reply> replies = new ConcurrentHashMap<>();
	private HttpServer portal;

	@Autowired
	private DatasetService service;

	@Autowired
	private DatasetRepository repository;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private MeterRegistry registry;

	@BeforeEach
	void startPortal() throws IOException {
		this.portal = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		this.portal.createContext("/", exchange -> {
			Reply reply = this.replies.getOrDefault(exchange.getRequestURI().getPath(), new Reply(404, ""));
			byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(reply.status(), body.length == 0 ? -1 : body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		this.portal.start();
		this.jdbc.sql("DELETE FROM dataset_feature").update();
		this.jdbc.sql("""
				UPDATE dataset SET url = :base || id, refreshed_at = NULL, feature_count = 0, last_error = NULL,
				                   last_error_at = NULL
				""").param("base", "http://localhost:" + this.portal.getAddress().getPort() + "/").update();
	}

	@AfterEach
	void stopPortal() {
		this.portal.stop(0);
		this.jdbc.sql("DELETE FROM dataset WHERE id > 3").update();
		this.jdbc.sql("DELETE FROM dataset_feature").update();
	}

	@Test
	void loadsEachDatasetWithItsConfiguredNameAndType() {
		reply(CLOTHES, 200, collection(feature("[-4.42454975,36.75433221,0]",
				"{\"NOMBRE\":\"Contenedor ropa Av Juan Grande De\",\"URL\":null,\"TITULARIDAD\":\"MUNICIPAL\"}")));
		// As published: a corrupt height, a line break in the text and a blank type.
		reply(CUTS, 200, collection(
				feature("[-4.39951767,36.72377581,4065143.42821068]",
						"{\"NOMBRE\":\"AFECTACION_1\",\"DESCRIPCION\":\"Corte para realizar\\r\\nobras\",\"TIPOAFECTACION\":\"Corte\",\"DESDE\":\"29/10/2025 9:30\"}"),
				feature("[-4.4,36.72]", "{\"DESCRIPCION\":\"Obras\",\"TIPOAFECTACION\":\" \"}")));

		this.service.refreshDue();

		assertThat(features(CLOTHES)).containsExactly("Contenedor de ropa usada|Contenedor ropa Av Juan Grande De|2");
		assertThat(features(CUTS)).containsExactly("Corte|Corte para realizar obras|2", "Afección al tráfico|Obras|2");
		assertThat(this.jdbc.sql("SELECT attributes ->> 'DESDE' FROM dataset_feature WHERE type = 'Corte'")
			.query(String.class).single()).isEqualTo("29/10/2025 9:30");
		assertThat(status(CUTS)).satisfies(status -> {
			assertThat(status.featureCount()).isEqualTo(2);
			assertThat(status.refreshedAt()).isNotNull();
			assertThat(status.lastError()).isNull();
		});
	}

	@Test
	void aReloadReplacesTheWholeDataset() {
		reply(CLOTHES, 200, collection(clothes("Uno"), clothes("Dos")));
		this.service.refreshDue();
		reply(CLOTHES, 200, collection(clothes("Tres")));
		makeDue(CLOTHES);

		this.service.refreshDue();

		assertThat(features(CLOTHES)).containsExactly("Contenedor de ropa usada|Tres|2");
		assertThat(this.registry.get("context.dataset.features").tag("dataset", CLOTHES).gauge().value()).isEqualTo(1);
		assertThat(this.registry.get("context.dataset.age.seconds").tag("dataset", CLOTHES).gauge().value())
			.isBetween(0.0, 60.0);
	}

	@Test
	void aFailedReloadKeepsThePreviousCopyAndRecordsTheError() {
		List<Reply> failures = List.of(
				new Reply(503, ""),
				new Reply(200, "<html>"),
				new Reply(200, "{\"type\":\"Feature\"}"),
				new Reply(200, collection()),
				// Projected coordinates, and a geometry that PostGIS rejects after a valid feature.
				new Reply(200, collection(feature("[373000.5,4065143.4]", "{\"NOMBRE\":\"UTM\"}"))),
				new Reply(200, collection(clothes("Válido"), "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Nada\"},\"properties\":{}}")));
		for (Reply failure : failures) {
			reply(CLOTHES, 200, collection(clothes("Uno")));
			makeDue(CLOTHES);
			this.service.refreshDue();
			makeDue(CLOTHES);
			double before = failedReloads();
			reply(CLOTHES, failure.status(), failure.body());

			this.service.refreshDue();

			assertThat(features(CLOTHES)).as(failure.body()).containsExactly("Contenedor de ropa usada|Uno|2");
			assertThat(status(CLOTHES).lastError()).as(failure.body()).isNotBlank();
			assertThat(status(CLOTHES).featureCount()).isEqualTo(1);
			assertThat(failedReloads()).isEqualTo(before + 1);
		}
		reply(CLOTHES, 200, collection(clothes("Dos")));
		this.service.refreshDue();
		assertThat(status(CLOTHES).lastError()).isNull();
	}

	@Test
	void skipsFeaturesWithoutGeometry() {
		reply(CLOTHES, 200, collection(clothes("Uno"), "{\"type\":\"Feature\",\"geometry\":null,\"properties\":null}"));

		this.service.refreshDue();

		assertThat(features(CLOTHES)).containsExactly("Contenedor de ropa usada|Uno|2");
	}

	@Test
	void eachDatasetIsReloadedWithItsOwnFrequency() {
		LocalDate today = LocalDate.now(MADRID);
		refreshedAt(CLOTHES, today.minusDays(13).atTime(0, 0).atZone(MADRID));
		refreshedAt(CUTS, today.atTime(0, 0).atZone(MADRID));
		assertThat(dueNames()).doesNotContain(CLOTHES, CUTS);

		// Less than 24 hours before a reload at 04:00, but already another day.
		refreshedAt(CLOTHES, today.minusDays(14).atTime(23, 59).atZone(MADRID));
		refreshedAt(CUTS, today.minusDays(1).atTime(23, 59).atZone(MADRID));
		assertThat(dueNames()).contains(CLOTHES, CUTS);
	}

	@Test
	void anotherDatasetWithTheSameFormatOnlyNeedsARow() {
		this.jdbc.sql("""
				INSERT INTO dataset (name, url, source, license, refresh_every_days, name_property, default_type)
				SELECT 'Zonas verdes', regexp_replace(url, '[0-9]+$', 'parks'), source, license, 14, 'NOMBRE', 'Zona verde'
				FROM dataset WHERE id = 1
				""").update();
		this.replies.put("/parks", new Reply(200, collection("""
				{"type":"Feature","geometry":{"type":"Polygon","coordinates":[[[-4.42,36.71],[-4.41,36.71],[-4.41,36.72],[-4.42,36.71]]]},
				 "properties":{"NOMBRE":"Parque"}}""")));

		this.service.refreshDue();

		assertThat(features("Zonas verdes")).containsExactly("Zona verde|Parque|2");
	}

	private List<String> dueNames() {
		return this.repository.findDue(LocalDate.now(MADRID), DatasetService.ZONE).stream().map(Dataset::name).toList();
	}

	private void reply(String dataset, int status, String body) {
		int id = this.jdbc.sql("SELECT id FROM dataset WHERE name = :name").param("name", dataset)
			.query(Integer.class).single();
		this.replies.put("/" + id, new Reply(status, body));
	}

	private void makeDue(String dataset) {
		refreshedAt(dataset, ZonedDateTime.now(MADRID).minusDays(30));
	}

	private void refreshedAt(String dataset, ZonedDateTime when) {
		this.jdbc.sql("UPDATE dataset SET refreshed_at = :when WHERE name = :name")
			.param("when", when.toOffsetDateTime()).param("name", dataset).update();
	}

	private double failedReloads() {
		var counter = this.registry.find("context.dataset.refresh").tags("dataset", CLOTHES, "result", "failure").counter();
		return counter == null ? 0 : counter.count();
	}

	private DatasetResponse status(String dataset) {
		return this.service.list().stream().filter(status -> status.name().equals(dataset)).findFirst().orElseThrow();
	}

	private List<String> features(String dataset) {
		return this.jdbc.sql("""
				SELECT f.type || '|' || f.name || '|' || ST_NDims(f.geom)
				FROM dataset_feature f JOIN dataset d ON d.id = f.dataset_id WHERE d.name = :name ORDER BY f.id
				""").param("name", dataset).query(String.class).list();
	}

	private static String clothes(String name) {
		return feature("[-4.42,36.72,0]", "{\"NOMBRE\":\"" + name + "\"}");
	}

	private static String feature(String coordinates, String properties) {
		return "{\"type\":\"Feature\",\"geometry\":{\"type\":\"Point\",\"coordinates\":" + coordinates
				+ "},\"properties\":" + properties + "}";
	}

	private static String collection(String... features) {
		return "{\"type\":\"FeatureCollection\",\"features\":[" + String.join(",", features) + "]}";
	}

}
