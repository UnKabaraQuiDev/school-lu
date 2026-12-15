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

	public PortalSession(final URI base, final Path cookieFile) {
		this.base = base;
		this.cookieFile = cookieFile;
		this.loadCookies();
		final var timeout = Timeout.ofSeconds(30);
		final var connections = PoolingHttpClientConnectionManagerBuilder.create()
				.setDefaultConnectionConfig(ConnectionConfig.custom().setConnectTimeout(timeout).build())
				.build();
		this.client = HttpClients.custom()
				.setConnectionManager(connections)
				.setDefaultCookieStore(this.cookies)
				.setDefaultRequestConfig(RequestConfig.custom().setResponseTimeout(timeout).build())
				.disableAutomaticRetries()
				.useSystemProperties()
				.build();
	}

	public JsonNode page(final String folder, final int start) throws IOException, InterruptedException {
		final var uri = new URIBuilder(this.base.resolve(PortalSession.ITEMS_API + "GetFolderContent")).addParameter("folderId", folder)
				.addParameter("startIndex", Integer.toString(start))
				.addParameter("numItems", Integer.toString(PortalSession.PAGE_SIZE))
				.addParameter("sorting", "ItemName");
		System.out.printf("Fetching folder %s at offset %d%n", folder, start);
		final var request = this.request(uri, "application/json, */*");
		return this.client.execute(request, response -> {
			final var entity = PortalSession.successfulBody(response.getCode(), response.getEntity(), "folder " + folder);
			if (entity.getContentType() == null || !entity.getContentType().toLowerCase(Locale.ROOT).contains("json")) {
				throw new IOException("Expected a JSON response for folder " + folder);
			}
			final var page = this.json.readTree(entity.getContent());
			if (page == null || !page.isObject()) {
				throw new IOException("Expected a JSON object for folder " + folder);
			}
			return page;
		});
	}

	public void download(final String fileId, final Path temporary) throws IOException, InterruptedException {
		final var uri = new URIBuilder(this.base.resolve(PortalSession.ITEMS_API + "Download")).addParameter("forceDownload", "true")
				.addParameter("fileId", fileId)
				.addParameter("tabId", "2319");
		final var request = this.request(uri, "*/*");
		request.setConfig(RequestConfig.custom().setResponseTimeout(Timeout.ofSeconds(60)).build());
		this.client.execute(request, response -> {
			final var entity = PortalSession.successfulBody(response.getCode(), response.getEntity(), "file " + fileId);
			try (var content = entity.getContent(); var output = Files.newOutputStream(temporary)) {
				content.transferTo(output);
			}
			return null;
		});
	}

	private HttpGet request(final URIBuilder uri, final String accept) throws InterruptedException {
		Thread.sleep(200);
		final var request = new HttpGet(uri.toString());
		request.setHeader("User-Agent", "Mozilla/5.0 (X11; Linux x86_64; rv:145.0) Gecko/20100101 Firefox/145.0");
		request.setHeader("Accept", accept);
		request.setHeader("Accept-Language", "en,en-US;q=0.5");
		request.setHeader("Referer", this.base.resolve("/Services/Examens").toString());
		request.setHeader("groupid", "-1");
		request.setHeader("moduleid", "21960");
		request.setHeader("tabid", "2319");
		request.setHeader("Sec-GPC", "1");
		request.setHeader("Cache-Control", "no-cache");
		request.setHeader("Pragma", "no-cache");
		return request;
	}

	private static HttpEntity successfulBody(final int status, final HttpEntity entity, final String item) throws IOException {
		if (status < 200 || status >= 300 || entity == null) {
			throw new IOException("Portal returned HTTP " + status + " for " + item);
		}
		return entity;
	}

	private void loadCookies() {
		if (!Files.exists(this.cookieFile)) {
			return;
		}
		try {
			for (final String line : Files.readAllLines(this.cookieFile)) {
				final boolean httpOnly = line.startsWith(PortalSession.HTTP_ONLY);
				if (line.isBlank() || line.startsWith("#") && !httpOnly) {
					continue;
				}
				final String[] fields = (httpOnly ? line.substring(PortalSession.HTTP_ONLY.length()) : line).split("\t", -1);
				if (fields.length != 7) {
					throw new IOException("Expected seven fields in a Netscape cookie entry");
				}
				final String domain = fields[0];
				final var cookie = new BasicClientCookie(fields[5], fields[6]);
				cookie.setDomain(domain.startsWith(".") ? domain.substring(1) : domain);
				if ("TRUE".equalsIgnoreCase(fields[1])) {
					cookie.setAttribute(Cookie.DOMAIN_ATTR, domain);
				}
				cookie.setPath(fields[2]);
				cookie.setSecure("TRUE".equalsIgnoreCase(fields[3]));
				cookie.setHttpOnly(httpOnly);
				if (!fields[4].isEmpty() && !"0".equals(fields[4])) {
					cookie.setExpiryDate(Instant.ofEpochSecond(Long.parseLong(fields[4])));
				}
				this.cookies.addCookie(cookie);
			}
		} catch (IOException | RuntimeException ex) {
			System.err.println("Could not load Netscape cookies from " + this.cookieFile);
		}
	}

	private void saveCookies() {
		try {
			Files.createDirectories(this.cookieFile.getParent());
			final var lines = new ArrayList<String>();
			lines.add("# Netscape HTTP Cookie File");
			for (final Cookie cookie : this.cookies.getCookies()) {
				final boolean subdomains = cookie.containsAttribute(Cookie.DOMAIN_ATTR);
				String domain = cookie.getDomain();
				if (subdomains && !domain.startsWith(".")) {
					domain = "." + domain;
				}
				// MozillaCookieJar uses an empty expiry field for session cookies.
				final Instant expiry = cookie.getExpiryInstant();
				lines.add(String.join("\t",
						(cookie.isHttpOnly() ? PortalSession.HTTP_ONLY : "") + domain,
						subdomains ? "TRUE" : "FALSE",
						cookie.getPath(),
						cookie.isSecure() ? "TRUE" : "FALSE",
						expiry == null ? "" : Long.toString(expiry.getEpochSecond()),
						cookie.getName(),
						cookie.getValue()));
			}
			final Path temporary = Files.createTempFile(this.cookieFile.getParent(), ".cookies-", ".tmp");
			try {
				Files.write(temporary, lines);
				FileUpdates.replace(temporary, this.cookieFile);
			} finally {
				Files.deleteIfExists(temporary);
			}
		} catch (IOException | RuntimeException ex) {
			System.err.println("Could not save Netscape cookies to " + this.cookieFile);
		}
	}

	@Override
	public void close() throws IOException {
		try (this.client) {
			this.saveCookies();
		}
	}
}
