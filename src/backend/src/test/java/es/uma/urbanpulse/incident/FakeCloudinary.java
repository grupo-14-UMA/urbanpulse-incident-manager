package es.uma.urbanpulse.incident;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.ToIntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/** A local stand-in for the Cloudinary API that records the calls and answers what each test decides. */
class FakeCloudinary {

	record Call(String action, String body) {

		String field(String name) {
			Matcher matcher = Pattern.compile("name=\"" + name + "\"\r\n\r\n([^\r]*)\r\n").matcher(this.body);
			return matcher.find() ? matcher.group(1) : null;
		}

	}

	private final HttpServer server;
	private final List<Call> calls = new CopyOnWriteArrayList<>();
	private volatile ToIntFunction<Call> answer = call -> 200;

	FakeCloudinary() {
		try {
			this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
		}
		catch (IOException exception) {
			throw new UncheckedIOException(exception);
		}
		this.server.createContext("/v1_1/test-cloud/image/", this::handle);
		this.server.setExecutor(Executors.newVirtualThreadPerTaskExecutor());
		this.server.start();
	}

	String url() {
		return "cloudinary://test-key:test-secret@test-cloud?upload_prefix=http://127.0.0.1:"
				+ this.server.getAddress().getPort();
	}

	/** Decides the HTTP status of each call. */
	void answerWith(ToIntFunction<Call> newAnswer) {
		this.answer = newAnswer;
	}

	void reset() {
		this.calls.clear();
		this.answer = call -> 200;
	}

	List<Call> calls() {
		return List.copyOf(this.calls);
	}

	List<Call> calls(String action) {
		return this.calls.stream().filter(call -> call.action().equals(action)).toList();
	}

	void stop() {
		this.server.stop(0);
	}

	private void handle(HttpExchange exchange) throws IOException {
		String path = exchange.getRequestURI().getPath();
		Call call = new Call(path.substring(path.lastIndexOf('/') + 1),
				new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.ISO_8859_1));
		this.calls.add(call);
		byte[] body = "{}".getBytes(StandardCharsets.UTF_8);
		exchange.sendResponseHeaders(this.answer.applyAsInt(call), body.length);
		exchange.getResponseBody().write(body);
		exchange.close();
	}

}
