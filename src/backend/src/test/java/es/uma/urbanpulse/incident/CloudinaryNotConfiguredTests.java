package es.uma.urbanpulse.incident;

import static es.uma.urbanpulse.TestAccounts.bearer;
import static es.uma.urbanpulse.TestAccounts.newCitizen;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

import es.uma.urbanpulse.LogLines;
import es.uma.urbanpulse.PostgisContainerConfiguration;
import es.uma.urbanpulse.auth.AuthResponse;
import es.uma.urbanpulse.incident.api.IncidentResponse;

@ExtendWith(OutputCaptureExtension.class)
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
		"urbanpulse.storage.provider=cloudinary", "urbanpulse.storage.cloudinary-url=" })
@AutoConfigureRestTestClient
@Import(PostgisContainerConfiguration.class)
class CloudinaryNotConfiguredTests {

	@Autowired
	private RestTestClient client;

	@Test
	void startsWithOneWarningAndOnlyThePhotosAnswer503(CapturedOutput output) {
		assertThat(LogLines.withMessage(output, "Photo storage not configured")).singleElement()
				.satisfies(line -> assertThat(LogLines.level(line)).isEqualTo("WARN"));

		AuthResponse citizen = newCitizen(this.client);
		IncidentResponse incident = this.client.post().uri("/api/incidents")
				.header("Authorization", bearer(citizen))
				.body(Map.of("title", "Bache", "description", "En la calzada.", "latitude", 36.72, "longitude", -4.42))
				.exchange().expectStatus().isCreated()
				.expectBody(IncidentResponse.class).returnResult().getResponseBody();

		HttpHeaders headers = new HttpHeaders();
		headers.setContentType(MediaType.IMAGE_JPEG);
		MultiValueMap<String, Object> multipart = new LinkedMultiValueMap<>();
		multipart.add("photos", new HttpEntity<>(
				new ByteArrayResource(new byte[] { (byte) 0xFF, (byte) 0xD8, (byte) 0xFF }) {
					@Override
					public String getFilename() {
						return "foto.jpg";
					}
				}, headers));
		this.client.post().uri("/api/incidents/{id}/photos", incident.id())
				.header("Authorization", bearer(citizen))
				.contentType(MediaType.MULTIPART_FORM_DATA)
				.body(multipart)
				.exchange().expectStatus().isEqualTo(503)
				.expectBody().jsonPath("$.message")
				.isEqualTo("El servicio de fotografías no está disponible. Inténtalo de nuevo en unos minutos.");
	}

}
