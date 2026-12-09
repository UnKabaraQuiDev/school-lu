package lu.kbra.school_lu.men;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Locale;

import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.cookie.BasicCookieStore;
import org.apache.hc.client5.http.cookie.Cookie;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.cookie.BasicClientCookie;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.HttpEntity;
import org.apache.hc.core5.net.URIBuilder;
import org.apache.hc.core5.util.Timeout;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import lu.kbra.school_lu.common.FileUpdates;

public final class PortalSession implements AutoCloseable {
	private static final int PAGE_SIZE = 20;
	public static final URI PORTAL = URI.create("https://portal.education.lu");
	private static final String ITEMS_API = "/DesktopModules/ResourceManager/API/Items/";
	private static final String HTTP_ONLY = "#HttpOnly_";

	private final BasicCookieStore cookies = new BasicCookieStore();
	private final ObjectMapper json = new ObjectMapper();
	private final CloseableHttpClient client;
	private final URI base;
	private final Path cookieFile;

	public PortalSession(URI base, Path cookieFile) {
		this.base = base;
		this.cookieFile = cookieFile;
		loadCookies();
		var timeout = Timeout.ofSeconds(30);
		var connections = PoolingHttpClientConnectionManagerBuilder.create()
				.setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(timeout).build())
				.build();
		client = HttpClients.custom()
				.setConnectionManager(connections)
				.setDefaultCookieStore(cookies)
				.setDefaultRequestConfig(RequestConfig.custom().setResponseTimeout(timeout).build())
				.disableAutomaticRetries()
				.useSystemProperties()
				.build();
	}

	public JsonNode page(String folder, int start) throws IOException, InterruptedException {
		var uri = new URIBuilder(base.resolve(ITEMS_API + "GetFolderContent")).addParameter("folderId", folder)
				.addParameter("startIndex", Integer.toString(start))
				.addParameter("numItems", Integer.toString(PAGE_SIZE))
				.addParameter("sorting", "ItemName");
		System.out.printf("Fetching folder %s at offset %d%n", folder, start);
		var request = request(uri, "application/json, */*");
		return client.execute(request, response -> {
			var entity = successfulBody(response.getCode(), response.getEntity(), "folder " + folder);
			if (entity.getContentType() == null || !entity.getContentType().toLowerCase(Locale.ROOT).contains("json")) {
				throw new IOException("Expected a JSON response for folder " + folder);
			}
			var page = json.readTree(entity.getContent());
			if (page == null || !page.isObject()) {
				throw new IOException("Expected a JSON object for folder " + folder);
			}
			return page;
		});
	}

	public void download(String fileId, Path temporary) throws IOException, InterruptedException {
		var uri = new URIBuilder(base.resolve(ITEMS_API + "Download")).addParameter("forceDownload", "true")
				.addParameter("fileId", fileId)
				.addParameter("tabId", "2319");
		var request = request(uri, "*/*");
		request.setConfig(RequestConfig.custom().setResponseTimeout(Timeout.ofSeconds(60)).build());
		client.execute(request, response -> {
			var entity = successfulBody(response.getCode(), response.getEntity(), "file " + fileId);
			try (var content = entity.getContent(); var output = Files.newOutputStream(temporary)) {
				content.transferTo(output);
			}
			return null;
		});
	}

	private HttpGet request(URIBuilder uri, String accept) throws InterruptedException {
		Thread.sleep(200);
		var request = new HttpGet(uri.toString());
		request.setHeader("User-Agent", "Mozilla/5.0 (X11; Linux x86_64; rv:145.0) Gecko/20100101 Firefox/145.0");
		request.setHeader("Accept", accept);
		request.setHeader("Accept-Language", "en,en-US;q=0.5");
		request.setHeader("Referer", base.resolve("/Services/Examens").toString());
		request.setHeader("groupid", "-1");
		request.setHeader("moduleid", "21960");
		request.setHeader("tabid", "2319");
		request.setHeader("Sec-GPC", "1");
		request.setHeader("Cache-Control", "no-cache");
		request.setHeader("Pragma", "no-cache");
		return request;
	}

	private static HttpEntity successfulBody(int status, HttpEntity entity, String item) throws IOException {
		if (status < 200 || status >= 300 || entity == null) {
			throw new IOException("Portal returned HTTP " + status + " for " + item);
		}
		return entity;
	}

	private void loadCookies() {
		if (!Files.exists(cookieFile)) {
			return;
		}
		try {
			for (String line : Files.readAllLines(cookieFile)) {
				boolean httpOnly = line.startsWith(HTTP_ONLY);
				if (line.isBlank() || (line.startsWith("#") && !httpOnly)) {
					continue;
				}
				String[] fields = (httpOnly ? line.substring(HTTP_ONLY.length()) : line).split("\t", -1);
				if (fields.length != 7) {
					throw new IOException("Expected seven fields in a Netscape cookie entry");
				}
				String domain = fields[0];
				var cookie = new BasicClientCookie(fields[5], fields[6]);
				cookie.setDomain(domain.startsWith(".") ? domain.substring(1) : domain);
				if ("TRUE".equalsIgnoreCase(fields[1])) {
					cookie.setAttribute(Cookie.DOMAIN_ATTR, domain);
				}
				cookie.setPath(fields[2]);
				cookie.setSecure("TRUE".equalsIgnoreCase(fields[3]));
				cookie.setHttpOnly(httpOnly);
				if (!fields[4].isEmpty() && !fields[4].equals("0")) {
					cookie.setExpiryDate(Instant.ofEpochSecond(Long.parseLong(fields[4])));
				}
				cookies.addCookie(cookie);
			}
		} catch (IOException | RuntimeException ex) {
			System.err.println("Could not load Netscape cookies from " + cookieFile);
		}
	}

	private void saveCookies() {
		try {
			Files.createDirectories(cookieFile.getParent());
			var lines = new ArrayList<String>();
			lines.add("# Netscape HTTP Cookie File");
			for (Cookie cookie : cookies.getCookies()) {
				boolean subdomains = cookie.containsAttribute(Cookie.DOMAIN_ATTR);
				String domain = cookie.getDomain();
				if (subdomains && !domain.startsWith(".")) {
					domain = "." + domain;
				}
				// MozillaCookieJar uses an empty expiry field for session cookies.
				Instant expiry = cookie.getExpiryInstant();
				lines.add(String.join("\t",
						(cookie.isHttpOnly() ? HTTP_ONLY : "") + domain,
						subdomains ? "TRUE" : "FALSE",
						cookie.getPath(),
						cookie.isSecure() ? "TRUE" : "FALSE",
						expiry == null ? "" : Long.toString(expiry.getEpochSecond()),
						cookie.getName(),
						cookie.getValue()));
			}
			Path temporary = Files.createTempFile(cookieFile.getParent(), ".cookies-", ".tmp");
			try {
				Files.write(temporary, lines);
				FileUpdates.replace(temporary, cookieFile);
			} finally {
				Files.deleteIfExists(temporary);
			}
		} catch (IOException | RuntimeException ex) {
			System.err.println("Could not save Netscape cookies to " + cookieFile);
		}
	}

	@Override
	public void close() throws IOException {
		try (client) {
			saveCookies();
		}
	}
}
