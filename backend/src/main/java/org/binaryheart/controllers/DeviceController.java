package org.binaryheart.controllers;

import static io.javalin.apibuilder.ApiBuilder.delete;
import static io.javalin.apibuilder.ApiBuilder.get;
import static io.javalin.apibuilder.ApiBuilder.path;
import static io.javalin.apibuilder.ApiBuilder.post;
import static io.javalin.apibuilder.ApiBuilder.put;

import com.google.inject.Inject;
import io.javalin.http.Context;
import io.javalin.http.ForbiddenResponse;
import io.javalin.openapi.HttpMethod;
import io.javalin.openapi.OpenApi;
import io.javalin.openapi.OpenApiContent;
import io.javalin.openapi.OpenApiParam;
import io.javalin.openapi.OpenApiRequestBody;
import io.javalin.openapi.OpenApiResponse;
import io.javalin.openapi.OpenApiSecurity;
import java.security.InvalidParameterException;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import org.binaryheart.auth.AppRole;
import org.binaryheart.enums.Status;
import org.binaryheart.exceptions.BadArgumentException;
import org.binaryheart.exceptions.DeviceNotFoundException;
import org.binaryheart.exceptions.DuplicateKeyException;
import org.binaryheart.exceptions.ForbiddenException;
import org.binaryheart.models.ChapterRole;
import org.binaryheart.requests.BulkInsertDevicesRequest;
import org.binaryheart.requests.DeviceListRequest;
import org.binaryheart.requests.InsertDesktopRequest;
import org.binaryheart.requests.InsertLaptopRequest;
import org.binaryheart.requests.InsertTabletRequest;
import org.binaryheart.responses.AvgTimeInInventoryResponse;
import org.binaryheart.responses.ChapterActivityStatsResponse;
import org.binaryheart.responses.ChapterInventorySummary;
import org.binaryheart.responses.CompletionRateResponse;
import org.binaryheart.responses.DashboardCountsResponse;
import org.binaryheart.responses.DeviceChangelogResponse;
import org.binaryheart.responses.GetDeviceResponse;
import org.binaryheart.responses.IdResponse;
import org.binaryheart.responses.IdsResponse;
import org.binaryheart.responses.MonthlyCountPoint;
import org.binaryheart.responses.MonthlyValuePoint;
import org.binaryheart.services.AuthorizationService;
import org.binaryheart.services.ChapterService;
import org.binaryheart.services.DeviceService;
import org.binaryheart.utils.PaginationUtil;
import org.binaryheart.utils.QueryParamUtil;

public class DeviceController {
	private static final List<String> VALID_TYPES = List.of("desktop", "laptop", "tablet", "total");
	private static final List<String> DEVICE_LIST_TYPES = List.of("Desktop", "Laptop", "Tablet");
	private static final List<String> VALID_STATUSES = List.of("active", "not-started", "in-progress",
		"fully-functional", "ready-to-donate", "donated", "sold");

	private final DeviceService service;
	private final ChapterService chapterService;
	private final AuthorizationService authorizationService;

	@Inject
	public DeviceController(DeviceService service, ChapterService chapterService,
		AuthorizationService authorizationService) {
		this.service = service;
		this.chapterService = chapterService;
		this.authorizationService = authorizationService;
	}

	public void registerRoutes() {
		path("/stats", () -> {
			get("/counts", this::getDashboardCounts, AppRole.AUTHENTICATED);
			get("/count/{type}", this::getDeviceCount, AppRole.AUTHENTICATED);
			get("/avg-time", this::getAvgTimeInInventory, AppRole.AUTHENTICATED);
			get("/completion-rate", this::getCompletionRate, AppRole.AUTHENTICATED);
			get("/chapter-activity", this::getChapterActivityStats, AppRole.AUTHENTICATED);
			get("/devices-received", this::getDevicesReceived, AppRole.AUTHENTICATED);
			get("/devices-donated", this::getDevicesDonated, AppRole.AUTHENTICATED);
			get("/donated-value", this::getDonatedDeviceValue, AppRole.AUTHENTICATED);
			get("/chapter-inventory", this::getChapterInventorySummary, AppRole.AUTHENTICATED);
		});
		get("/{id}", this::getDevice, AppRole.AUTHENTICATED);
		get("/{id}/changelog", this::getDeviceChangelog, AppRole.AUTHENTICATED);
		get("", this::getAllDevices, AppRole.AUTHENTICATED);
		delete("/{id}", this::deleteDevice, AppRole.INVENTORY_ADMIN);
		post("/desktop", this::insertDesktop, AppRole.AUTHENTICATED);
		post("/laptop", this::insertLaptop, AppRole.AUTHENTICATED);
		post("/tablet", this::insertTablet, AppRole.AUTHENTICATED);
		post("/bulk", this::insertBulkDevices, AppRole.AUTHENTICATED);
		put("/desktop/{id}", this::updateDesktop, AppRole.AUTHENTICATED);
		put("/laptop/{id}", this::updateLaptop, AppRole.AUTHENTICATED);
		put("/tablet/{id}", this::updateTablet, AppRole.AUTHENTICATED);
	}

	@OpenApi(
		path = "/api/devices/bulk",
		methods = {HttpMethod.POST},
		tags = {"Devices"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Add multiple matching devices",
		description = "Adds 1 to 100 matching devices in a single transaction",
		requestBody = @OpenApiRequestBody(
			required = true,
			content = {@OpenApiContent(
				from = BulkInsertDevicesRequest.class)}),
		responses = {@OpenApiResponse(
			status = "201",
			description = "Devices added successfully; returns all generated asset ids",
			content = {@OpenApiContent(
				from = IdsResponse.class)}), @OpenApiResponse(
					status = "400",
					description = "Missing parameters or invalid field values"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void insertBulkDevices(Context ctx) {
		BulkInsertDevicesRequest body = ctx.bodyAsClass(BulkInsertDevicesRequest.class);
		LocalDate acquisitionDate = body.acquisitionDate() == null ? LocalDate.now() : body.acquisitionDate();
		BulkInsertDevicesRequest request = new BulkInsertDevicesRequest(body.count(), body.type(), body.chapterId(),
			body.manufacturer(), body.model(), body.year(), body.donorId(), acquisitionDate);

		if (request.count() < 1 || request.count() > 100) {
			ctx.status(400).result("Count must be between 1 and 100");
			return;
		}
		if (!List.of("Desktop", "Laptop", "Tablet").contains(request.type())) {
			ctx.status(400).result("Type must be Desktop, Laptop, or Tablet");
			return;
		}
		if (request.chapterId() == 0 || request.manufacturer() == null || request.manufacturer().isBlank()
			|| request.model() == null || request.model().isBlank() || request.year() < 1980
			|| request.year() > LocalDate.now().getYear()) {
			ctx.status(400).result("Missing required parameters or invalid year");
			return;
		}
		if (request.donorId() != null && request.donorId() <= 0) {
			ctx.status(400).result("Donor ID must be positive or not specified");
			return;
		}
		if (request.acquisitionDate().isAfter(LocalDate.now())) {
			ctx.status(400).result("Acquisition date cannot be in the future");
			return;
		}

		try {
			authorizationService.requireChapterEditAccess(ctx.<List<ChapterRole>>attribute("chapterRoles"),
				request.chapterId());
			List<Integer> ids = service.insertBulkDevices(request, ctx.attribute("accountName"));
			ctx.status(201).json(new IdsResponse(ids));
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	private static List<Integer> parseChapterIds(Context ctx) throws BadArgumentException {
		String raw = ctx.queryParam("chapters");
		if (raw == null || raw.isBlank())
			return List.of();
		try {
			return Arrays.stream(raw.split(",")).map(String::trim).filter(s -> !s.isEmpty()).map(Integer::parseInt)
				.collect(Collectors.toList());
		} catch (NumberFormatException e) {
			throw new BadArgumentException("Invalid chapter ID in 'chapters' parameter: " + raw);
		}
	}

	@OpenApi(
		path = "/api/devices/stats/counts",
		methods = {HttpMethod.GET},
		tags = {"Device Stats"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "All dashboard counts in a single request",
		description = "Returns pipeline, device-type, and stuck counts needed by the dashboard in one call, "
			+ "optionally filtered to specific chapters. "
			+ "Pipeline counts (not-started, in-progress, fully-functional, ready-to-donate, donated) cover all device types. "
			+ "Active type counts (desktop, laptop, tablet, total) exclude Donated, Sold, and Scrapped devices.",
		queryParams = {@OpenApiParam(
			name = "chapters",
			required = false,
			description = "Comma-separated list of chapter IDs to filter by. Defaults to all accessible chapters.")},
		responses = {@OpenApiResponse(
			status = "200",
			description = "Dashboard counts retrieved successfully",
			content = {@OpenApiContent(
				from = DashboardCountsResponse.class)}), @OpenApiResponse(
					status = "400",
					description = "Invalid chapter ID"),
				@OpenApiResponse(
					status = "403",
					description = "Access denied for a requested chapter"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void getDashboardCounts(Context ctx) {
		try {
			List<Integer> requestedChapterIds = parseChapterIds(ctx);
			List<Integer> userChapterIds = ctx.attribute("chapterIds");
			ctx.status(200).json(service.getDashboardCounts(requestedChapterIds, userChapterIds));
		} catch (BadArgumentException e) {
			ctx.status(400).result(e.getMessage());
		} catch (ForbiddenException e) {
			ctx.status(403).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/stats/count/{type}",
		methods = {HttpMethod.GET},
		tags = {"Device Stats"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Retrieve the number of devices of a given type",
		description = "Returns the count of devices by type and status, optionally filtered to specific chapters. "
			+ "Status values: active (default), not-started, in-progress, fully-functional, ready-to-donate, donated, sold. "
			+ "Type values: desktop, laptop, tablet, total.",
		pathParams = {@OpenApiParam(
			name = "type",
			description = "Device type: desktop, laptop, tablet, or total")},
		queryParams = {@OpenApiParam(
			name = "status",
			required = false,
			description = "Filter by status: active (default), not-started, in-progress, fully-functional, ready-to-donate, donated, sold"),
				@OpenApiParam(
					name = "chapters",
					required = false,
					description = "Comma-separated list of chapter IDs to filter by. Defaults to all accessible chapters.")},
		responses = {@OpenApiResponse(
			status = "200",
			description = "Count retrieved successfully",
			content = {@OpenApiContent(
				from = Integer.class)}), @OpenApiResponse(
					status = "400",
					description = "Invalid device type, status, or chapter ID"),
				@OpenApiResponse(
					status = "403",
					description = "Access denied for a requested chapter"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void getDeviceCount(Context ctx) {
		String type = ctx.pathParam("type").toLowerCase();
		String status = ctx.queryParam("status") == null ? "active" : ctx.queryParam("status").toLowerCase();
		if (!VALID_TYPES.contains(type)) {
			ctx.status(400).result("Unknown device type: " + type);
			return;
		}
		if (!VALID_STATUSES.contains(status)) {
			ctx.status(400).result("Unknown status: " + status);
			return;
		}

		try {
			List<Integer> requestedChapterIds = parseChapterIds(ctx);
			List<Integer> userChapterIds = ctx.attribute("chapterIds");
			int count = service.getDeviceCount(type, status, requestedChapterIds, userChapterIds);
			ctx.status(200).json(count);
		} catch (BadArgumentException e) {
			ctx.status(400).result(e.getMessage());
		} catch (ForbiddenException e) {
			ctx.status(403).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/stats/avg-time",
		methods = {HttpMethod.GET},
		tags = {"Device Stats"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Average time from acquisition to donation",
		description = "Returns the average number of days between acquisition and donation for donated devices, "
			+ "optionally filtered to specific chapters.",
		queryParams = {@OpenApiParam(
			name = "chapters",
			required = false,
			description = "Comma-separated chapter IDs. Defaults to all accessible chapters.")},
		responses = {@OpenApiResponse(
			status = "200",
			description = "Average time retrieved successfully",
			content = {@OpenApiContent(
				from = AvgTimeInInventoryResponse.class)}), @OpenApiResponse(
					status = "403",
					description = "Access denied for a requested chapter"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void getAvgTimeInInventory(Context ctx) {
		try {
			List<Integer> requestedChapterIds = parseChapterIds(ctx);
			List<Integer> userChapterIds = ctx.attribute("chapterIds");
			ctx.status(200).json(service.getAvgTimeInInventory(requestedChapterIds, userChapterIds));
		} catch (BadArgumentException e) {
			ctx.status(400).result(e.getMessage());
		} catch (ForbiddenException e) {
			ctx.status(403).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/stats/completion-rate",
		methods = {HttpMethod.GET},
		tags = {"Device Stats"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Donated vs total (non-scrapped) device completion rate",
		description = "Returns the count of donated devices and the count of all non-scrapped/unknown devices, "
			+ "optionally filtered to specific chapters.",
		queryParams = {@OpenApiParam(
			name = "chapters",
			required = false,
			description = "Comma-separated chapter IDs. Defaults to all accessible chapters.")},
		responses = {@OpenApiResponse(
			status = "200",
			description = "Completion rate data retrieved successfully",
			content = {@OpenApiContent(
				from = CompletionRateResponse.class)}), @OpenApiResponse(
					status = "403",
					description = "Access denied for a requested chapter"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void getCompletionRate(Context ctx) {
		try {
			List<Integer> requestedChapterIds = parseChapterIds(ctx);
			List<Integer> userChapterIds = ctx.attribute("chapterIds");
			ctx.status(200).json(service.getCompletionRate(requestedChapterIds, userChapterIds));
		} catch (BadArgumentException e) {
			ctx.status(400).result(e.getMessage());
		} catch (ForbiddenException e) {
			ctx.status(403).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/stats/chapter-activity",
		methods = {HttpMethod.GET},
		tags = {"Device Stats"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Chapter activity summary",
		description = "Returns counts of active chapters, chapters working on devices, and chapters with pickups ready, "
			+ "across all chapters visible to the caller.",
		responses = {@OpenApiResponse(
			status = "200",
			description = "Chapter activity stats retrieved successfully",
			content = {@OpenApiContent(
				from = ChapterActivityStatsResponse.class)}), @OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void getChapterActivityStats(Context ctx) {
		try {
			List<Integer> userChapterIds = ctx.attribute("chapterIds");
			ctx.status(200).json(service.getChapterActivityStats(userChapterIds));
		} catch (ForbiddenException e) {
			ctx.status(403).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/stats/devices-received",
		methods = {HttpMethod.GET},
		tags = {"Device Stats"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Monthly devices received",
		description = "Returns the count of devices received (by acquisition date) per month for the last N months (default 12). "
			+ "Optionally filtered to specific chapters.",
		queryParams = {@OpenApiParam(
			name = "months",
			required = false,
			description = "Number of months to look back (1-120, default 12)"),
				@OpenApiParam(
					name = "chapters",
					required = false,
					description = "Comma-separated chapter IDs. Defaults to all accessible chapters.")},
		responses = {@OpenApiResponse(
			status = "200",
			description = "Monthly received data retrieved successfully",
			content = {@OpenApiContent(
				from = MonthlyCountPoint[].class)}), @OpenApiResponse(
					status = "400",
					description = "Invalid months value or chapter ID"),
				@OpenApiResponse(
					status = "403",
					description = "Access denied for a requested chapter"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void getDevicesReceived(Context ctx) {
		try {
			int months = parseMonths(ctx);
			List<Integer> requestedChapterIds = parseChapterIds(ctx);
			List<Integer> userChapterIds = ctx.attribute("chapterIds");
			ctx.status(200).json(service.getDevicesReceived(requestedChapterIds, userChapterIds, months));
		} catch (BadArgumentException e) {
			ctx.status(400).result(e.getMessage());
		} catch (ForbiddenException e) {
			ctx.status(403).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/stats/devices-donated",
		methods = {HttpMethod.GET},
		tags = {"Device Stats"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Monthly devices donated",
		description = "Returns the count of devices donated per month for the last N months (default 12). "
			+ "Optionally filtered to specific chapters.",
		queryParams = {@OpenApiParam(
			name = "months",
			required = false,
			description = "Number of months to look back (1-120, default 12)"),
				@OpenApiParam(
					name = "chapters",
					required = false,
					description = "Comma-separated chapter IDs. Defaults to all accessible chapters.")},
		responses = {@OpenApiResponse(
			status = "200",
			description = "Monthly donated data retrieved successfully",
			content = {@OpenApiContent(
				from = MonthlyCountPoint[].class)}), @OpenApiResponse(
					status = "400",
					description = "Invalid months value or chapter ID"),
				@OpenApiResponse(
					status = "403",
					description = "Access denied for a requested chapter"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void getDevicesDonated(Context ctx) {
		try {
			int months = parseMonths(ctx);
			List<Integer> requestedChapterIds = parseChapterIds(ctx);
			List<Integer> userChapterIds = ctx.attribute("chapterIds");
			ctx.status(200).json(service.getDevicesDonated(requestedChapterIds, userChapterIds, months));
		} catch (BadArgumentException e) {
			ctx.status(400).result(e.getMessage());
		} catch (ForbiddenException e) {
			ctx.status(403).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/stats/donated-value",
		methods = {HttpMethod.GET},
		tags = {"Device Stats"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Monthly value of donated devices",
		description = "Returns the total value of donated devices per month for the last N months (default 12). "
			+ "Optionally filtered to specific chapters.",
		queryParams = {@OpenApiParam(
			name = "months",
			required = false,
			description = "Number of months to look back (1-120, default 12)"),
				@OpenApiParam(
					name = "chapters",
					required = false,
					description = "Comma-separated chapter IDs. Defaults to all accessible chapters.")},
		responses = {@OpenApiResponse(
			status = "200",
			description = "Monthly value data retrieved successfully",
			content = {@OpenApiContent(
				from = MonthlyValuePoint[].class)}), @OpenApiResponse(
					status = "400",
					description = "Invalid months value or chapter ID"),
				@OpenApiResponse(
					status = "403",
					description = "Access denied for a requested chapter"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void getDonatedDeviceValue(Context ctx) {
		try {
			int months = parseMonths(ctx);
			List<Integer> requestedChapterIds = parseChapterIds(ctx);
			List<Integer> userChapterIds = ctx.attribute("chapterIds");
			ctx.status(200).json(service.getDonatedDeviceValue(requestedChapterIds, userChapterIds, months));
		} catch (BadArgumentException e) {
			ctx.status(400).result(e.getMessage());
		} catch (ForbiddenException e) {
			ctx.status(403).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	private static int parseMonths(Context ctx) throws BadArgumentException {
		String raw = ctx.queryParam("months");
		if (raw == null || raw.isBlank())
			return 12;
		try {
			int months = Integer.parseInt(raw.trim());
			if (months < 1 || months > 120)
				throw new BadArgumentException("months must be between 1 and 120");
			return months;
		} catch (NumberFormatException e) {
			throw new BadArgumentException("Invalid value for 'months': " + raw);
		}
	}

	@OpenApi(
		path = "/api/devices/{id}",
		methods = {HttpMethod.GET},
		tags = {"Devices"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Retrieve a device with a specific ID",
		description = "Returns the device with the given ID.",
		pathParams = {@OpenApiParam(
			name = "id",
			description = "Device ID: A unique number assigned to each device")},
		responses = {@OpenApiResponse(
			status = "200",
			description = "Device retrieved successfully",
			content = {@OpenApiContent(
				from = GetDeviceResponse.class)}), @OpenApiResponse(
					status = "400",
					description = "Non-numeric or non-positive device ID"),
				@OpenApiResponse(
					status = "404",
					description = "ID does not match any existing devices"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void getDevice(Context ctx) {
		String idStr = ctx.pathParam("id");
		try {
			int id = Integer.parseInt(idStr);
			if (id <= 0) {
				ctx.status(400).result("Device ID must be positive");
				return;
			}
			GetDeviceResponse result = service.getDevice(id);
			Integer deviceChapterId = chapterService.getChapterIdByName(result.chapter());
			if (deviceChapterId == null)
				throw new ForbiddenResponse("Access denied");
			authorizationService.requireChapterReadAccess(ctx.<List<ChapterRole>>attribute("chapterRoles"),
				deviceChapterId);
			ctx.status(200).json(result);
		} catch (NumberFormatException e) {
			ctx.status(400).result("Non-numeric device ID: " + idStr);
		} catch (DeviceNotFoundException e) {
			ctx.status(404).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/{id}",
		methods = {HttpMethod.DELETE},
		tags = {"Devices"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Delete a device",
		description = "Permanently deletes a device. National Admins may delete any device. Inventory Admins "
			+ "may delete devices within their administered chapters; an Inventory Admin at National covers all chapters.",
		pathParams = {@OpenApiParam(
			name = "id",
			required = true,
			description = "Device ID to delete")},
		responses = {@OpenApiResponse(
			status = "204",
			description = "Device deleted successfully"),
				@OpenApiResponse(
					status = "400",
					description = "Non-numeric or non-positive device ID"),
				@OpenApiResponse(
					status = "403",
					description = "Caller is not an Inventory Admin for this chapter or a National Admin"),
				@OpenApiResponse(
					status = "404",
					description = "Device does not exist"),
				@OpenApiResponse(
					status = "409",
					description = "Device still has installed parts"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void deleteDevice(Context ctx) {
		String idStr = ctx.pathParam("id");
		try {
			int id = Integer.parseInt(idStr);
			if (id <= 0) {
				ctx.status(400).result("Device ID must be positive");
				return;
			}

			List<ChapterRole> chapterRoles = ctx.attribute("chapterRoles");
			int nationalId = chapterService.getNationalChapterId();
			if (chapterRoles == null || chapterRoles.stream()
				.noneMatch(role -> role.chapterId() == nationalId && "Admin".equals(role.role()))) {
				if (chapterRoles == null
					|| chapterRoles.stream().noneMatch(role -> "Inventory Admin".equals(role.role()))) {
					throw new ForbiddenResponse("Only National Admins or Inventory Admins may delete devices");
				}
				GetDeviceResponse device = service.getDevice(id);
				Integer chapterId = chapterService.getChapterIdByName(device.chapter());
				if (chapterId == null || chapterRoles.stream().noneMatch(role -> "Inventory Admin".equals(role.role())
					&& (role.chapterId() == nationalId || role.chapterId() == chapterId))) {
					throw new ForbiddenResponse("Inventory Admin access is required for this chapter");
				}
				chapterService.requireActive(chapterId);
			}

			List<Integer> deleteChapterIds = chapterRoles.stream()
				.filter(role -> "Inventory Admin".equals(role.role())
					|| ("Admin".equals(role.role()) && role.chapterId() == nationalId))
				.map(ChapterRole::chapterId).distinct().toList();
			service.deleteDevice(id, ctx.attribute("accountName"),
				deleteChapterIds.contains(nationalId) ? null : deleteChapterIds);
			ctx.status(204);
		} catch (NumberFormatException e) {
			ctx.status(400).result("Non-numeric device ID: " + idStr);
		} catch (DeviceNotFoundException e) {
			ctx.status(404).result(e.getMessage());
		} catch (SQLException e) {
			if ("23503".equals(e.getSQLState())) {
				ctx.status(409).result("Device cannot be deleted while parts are installed");
			} else {
				ctx.status(500).result("Database error: " + e.getMessage());
			}
		}
	}

	@OpenApi(
		path = "/api/devices",
		methods = {HttpMethod.GET},
		tags = {"Devices"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Retrieve a page of devices",
		description = "Returns a filtered, sorted, paginated page of devices the user can access. "
			+ "pageSize is required; results are ordered by the requested sort column then id.",
		queryParams = {@OpenApiParam(
			name = "pageSize",
			required = true,
			type = Integer.class,
			description = "Number of records per page (1-1000). Required."),
				@OpenApiParam(
					name = "pageKey",
					required = false,
					type = Integer.class,
					description = "Zero-based page index. Defaults to 0."),
				@OpenApiParam(
					name = "search",
					required = false,
					description = "Free-text search matched against every device field "
						+ "(id, manufacturer, model, cpu, chapter, status, operating system, etc.)."),
				@OpenApiParam(
					name = "types",
					required = false,
					description = "Comma-separated device types: Desktop, Laptop, and Tablet."),
				@OpenApiParam(
					name = "statuses",
					required = false,
					description = "Comma-separated exact statuses, e.g. 'Not Started,Ready To Donate'."),
				@OpenApiParam(
					name = "operatingSystems",
					required = false,
					description = "Comma-separated exact operating systems from GET /api/lookup."),
				@OpenApiParam(
					name = "includeUnspecifiedOperatingSystem",
					required = false,
					type = Boolean.class,
					description = "Include devices whose operating system is not specified."),
				@OpenApiParam(
					name = "chapter",
					required = false,
					type = Integer.class,
					description = "Restrict to a single chapter id (must be within the user's access)."),
				@OpenApiParam(
					name = "stuckOnly",
					required = false,
					type = Boolean.class,
					description = "Return only stuck devices. Other supplied filters still apply."),
				@OpenApiParam(
					name = "donorId",
					required = false,
					type = Integer.class,
					description = "Restrict to devices donated by this party id."),
				@OpenApiParam(
					name = "recipientId",
					required = false,
					type = Integer.class,
					description = "Restrict to devices received by this party id."),
				@OpenApiParam(
					name = "yearFrom",
					required = false,
					type = Integer.class,
					description = "Minimum model year (inclusive)."),
				@OpenApiParam(
					name = "yearTo",
					required = false,
					type = Integer.class,
					description = "Maximum model year (inclusive)."),
				@OpenApiParam(
					name = "acquiredFrom",
					required = false,
					description = "Earliest acquisition date (inclusive), YYYY-MM-DD."),
				@OpenApiParam(
					name = "acquiredTo",
					required = false,
					description = "Latest acquisition date (inclusive), YYYY-MM-DD."),
				@OpenApiParam(
					name = "sort",
					required = false,
					description = "Sort column: id, type, manufacturer, model, year, cpu, operatingSystem, "
						+ "ram, storage, status, chapter or acquisitionDate. Defaults to id."),
				@OpenApiParam(
					name = "dir",
					required = false,
					description = "Sort direction: asc (default) or desc.")},
		responses = {@OpenApiResponse(
			status = "200",
			description = "Devices retrieved successfully",
			content = {@OpenApiContent(
				from = GetDeviceResponse[].class)}), @OpenApiResponse(
					status = "400",
					description = "Missing/invalid pagination or filter parameters"),
				@OpenApiResponse(
					status = "403",
					description = "Access denied for the requested chapter"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void getAllDevices(Context ctx) {
		try {
			List<Integer> userChapterIds = ctx.attribute("chapterIds");
			int pageSize = PaginationUtil.parsePageSize(ctx);
			int pageKey = PaginationUtil.parsePageKey(ctx);
			Integer chapterId = QueryParamUtil.intParam(ctx, "chapter");
			Integer yearFrom = QueryParamUtil.intParam(ctx, "yearFrom");
			Integer yearTo = QueryParamUtil.intParam(ctx, "yearTo");
			if (yearFrom != null && yearTo != null && yearFrom > yearTo) {
				throw new BadArgumentException("yearFrom must be less than or equal to yearTo");
			}
			LocalDate acquiredFrom = QueryParamUtil.dateParam(ctx, "acquiredFrom");
			LocalDate acquiredTo = QueryParamUtil.dateParam(ctx, "acquiredTo");
			if (acquiredFrom != null && acquiredTo != null && acquiredFrom.isAfter(acquiredTo)) {
				throw new BadArgumentException("acquiredFrom must be on or before acquiredTo");
			}
			DeviceListRequest q = new DeviceListRequest(QueryParamUtil.stringParam(ctx, "search"),
				parseDeviceTypes(ctx), parseDeviceStatuses(ctx), parseOperatingSystems(ctx),
				QueryParamUtil.boolParam(ctx, "includeUnspecifiedOperatingSystem", false),
				QueryParamUtil.boolParam(ctx, "stuckOnly", false), QueryParamUtil.intParam(ctx, "donorId"),
				QueryParamUtil.intParam(ctx, "recipientId"), QueryParamUtil.stringParam(ctx, "sort"),
				QueryParamUtil.stringParam(ctx, "dir"), yearFrom, yearTo, acquiredFrom, acquiredTo, pageSize,
				pageKey * pageSize);
			List<GetDeviceResponse> devices = service.getDevices(userChapterIds, chapterId, q);
			ctx.status(200).json(devices.toArray(new GetDeviceResponse[0]));
		} catch (BadArgumentException e) {
			ctx.status(400).result(e.getMessage());
		} catch (ForbiddenException e) {
			ctx.status(403).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	private static List<String> parseDeviceTypes(Context ctx) throws BadArgumentException {
		String value = QueryParamUtil.stringParam(ctx, "types");
		if (value == null) {
			return null;
		}
		List<String> types = new ArrayList<>();
		for (String typeValue : value.split(",")) {
			String type = typeValue.trim();
			if (!DEVICE_LIST_TYPES.contains(type)) {
				throw new BadArgumentException("types contains an invalid device type: " + value);
			}
			if (!types.contains(type)) {
				types.add(type);
			}
		}
		return types;
	}

	private static List<String> parseDeviceStatuses(Context ctx) throws BadArgumentException {
		String value = QueryParamUtil.stringParam(ctx, "statuses");
		if (value == null) {
			return null;
		}
		List<String> statuses = new ArrayList<>();
		try {
			for (String statusValue : value.split(",")) {
				String status = Status.fromDatabaseValue(statusValue.trim()).getDatabaseValue();
				if (!statuses.contains(status)) {
					statuses.add(status);
				}
			}
			return statuses;
		} catch (IllegalArgumentException e) {
			throw new BadArgumentException("statuses contains an invalid device status: " + value);
		}
	}

	private static List<String> parseOperatingSystems(Context ctx) throws BadArgumentException {
		String value = QueryParamUtil.stringParam(ctx, "operatingSystems");
		if (value == null) {
			return null;
		}
		List<String> operatingSystems = new ArrayList<>();
		for (String operatingSystemValue : value.split(",")) {
			String operatingSystem = operatingSystemValue.trim();
			if (operatingSystem.isEmpty()) {
				throw new BadArgumentException("operatingSystems contains an empty value");
			}
			if (!operatingSystems.contains(operatingSystem)) {
				operatingSystems.add(operatingSystem);
			}
		}
		return operatingSystems;
	}

	@OpenApi(
		path = "/api/devices/stats/chapter-inventory",
		methods = {HttpMethod.GET},
		tags = {"Device Stats"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Per-chapter inventory rollup",
		description = "Returns device (by type and status), part and tool counts for each chapter the user can access.",
		responses = {@OpenApiResponse(
			status = "200",
			description = "Chapter inventory summary retrieved successfully",
			content = {@OpenApiContent(
				from = ChapterInventorySummary[].class)}), @OpenApiResponse(
					status = "403",
					description = "Access denied for a requested chapter"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void getChapterInventorySummary(Context ctx) {
		try {
			List<Integer> userChapterIds = ctx.attribute("chapterIds");
			ctx.status(200).json(service.getChapterInventorySummary(userChapterIds));
		} catch (ForbiddenException e) {
			ctx.status(403).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/desktop",
		methods = {HttpMethod.POST},
		tags = {"Devices"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Add a new desktop to the database",
		description = "Adds a desktop with the specified attributes",
		requestBody = @OpenApiRequestBody(
			required = true,
			content = {@OpenApiContent(
				from = InsertDesktopRequest.class,
				example = """
					{
					  "chapterId": 1,
					  "manufacturer": "Dell",
					  "model": "Optiplex 7010",
					  "year": 2022,
					  "status": "Not Started",
					  "assetId": null,
					  "cpu": null,
					  "ram": null,
					  "ramGeneration": null,
					  "storageAmount": null,
					  "storageType": null,
					  "value": null,
					  "acquisitionDate": null,
					  "recipientId": null,
					  "donorId": null,
					  "hasWifi": null
					}""")}),
		responses = {@OpenApiResponse(
			status = "201",
			description = "Desktop added successfully; returns the new asset id",
			content = {@OpenApiContent(
				from = IdResponse.class)}), @OpenApiResponse(
					status = "400",
					description = "Missing required parameters or invalid field values"),
				@OpenApiResponse(
					status = "409",
					description = "Asset ID already exists"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void insertDesktop(Context ctx) {
		InsertDesktopRequest request = ctx.bodyAsClass(InsertDesktopRequest.class);
		if (request.chapterId() == 0 || request.manufacturer() == null || request.manufacturer().isBlank()
			|| request.model() == null || request.year() == 0 || request.status() == null) {
			ctx.status(400).result("Missing required parameters");
			return;
		}
		if (request.ram() != null && request.ram() <= 0) {
			ctx.status(400).result("RAM amount must be positive or not specified");
			return;
		}
		if (request.storageAmount() != null && request.storageAmount() <= 0) {
			ctx.status(400).result("Storage amount must be positive or not specified");
			return;
		}
		if (request.value() != null && request.value() < 0) {
			ctx.status(400).result("Value must be non-negative or not specified");
			return;
		}
		if (request.acquisitionDate() != null && request.acquisitionDate().isAfter(java.time.LocalDate.now())) {
			ctx.status(400).result("Acquisition date cannot be in the future");
			return;
		}
		if (request.assetId() != null && request.assetId() <= 0) {
			ctx.status(400).result("Asset ID must be positive or not specified");
			return;
		}

		try {
			authorizationService.requireChapterEditAccess(ctx.<List<ChapterRole>>attribute("chapterRoles"),
				request.chapterId());
			int newId = service.insertDesktop(request, ctx.attribute("accountName"));
			ctx.status(201).json(new IdResponse(newId));
		} catch (DuplicateKeyException e) {
			ctx.status(409).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/laptop",
		methods = {HttpMethod.POST},
		tags = {"Devices"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Add a new laptop to the database",
		description = "Adds a laptop with the specified attributes",
		requestBody = @OpenApiRequestBody(
			required = true,
			content = {@OpenApiContent(
				from = InsertLaptopRequest.class,
				example = """
					{
					  "chapterId": 1,
					  "manufacturer": "Dell",
					  "model": "Optiplex 7010",
					  "year": 2022,
					  "status": "Not Started",
					  "includesCharger": "Included",
					  "assetId": null,
					  "cpu": null,
					  "ram": null,
					  "ramGeneration": null,
					  "storageAmount": null,
					  "storageType": null,
					  "value": null,
					  "acquisitionDate": null,
					  "recipientId": null,
					  "donorId": null,
					  "designBatteryCapacity": null,
					  "actualBatteryCapacity": null
					}""")}),
		responses = {@OpenApiResponse(
			status = "201",
			description = "Laptop added successfully; returns the new asset id",
			content = {@OpenApiContent(
				from = IdResponse.class)}), @OpenApiResponse(
					status = "400",
					description = "Missing required parameters or invalid field values"),
				@OpenApiResponse(
					status = "409",
					description = "Asset ID already exists"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void insertLaptop(Context ctx) {
		InsertLaptopRequest request = ctx.bodyAsClass(InsertLaptopRequest.class);
		if (request.chapterId() == 0 || request.manufacturer() == null || request.manufacturer().isBlank()
			|| request.model() == null || request.year() == 0 || request.status() == null
			|| request.includesCharger() == null) {
			ctx.status(400).result("Missing required parameters");
			return;
		}
		if (request.ram() != null && request.ram() <= 0) {
			ctx.status(400).result("RAM amount must be positive or not specified");
			return;
		}
		if (request.storageAmount() != null && request.storageAmount() <= 0) {
			ctx.status(400).result("Storage amount must be positive or not specified");
			return;
		}
		if (request.value() != null && request.value() < 0) {
			ctx.status(400).result("Value must be non-negative or not specified");
			return;
		}
		if (request.acquisitionDate() != null && request.acquisitionDate().isAfter(java.time.LocalDate.now())) {
			ctx.status(400).result("Acquisition date cannot be in the future");
			return;
		}
		if (request.assetId() != null && request.assetId() <= 0) {
			ctx.status(400).result("Asset ID must be positive or not specified");
			return;
		}
		if (request.designBatteryCapacity() != null && request.designBatteryCapacity() <= 0) {
			ctx.status(400).result("Design battery capacity must be positive or not specified");
			return;
		}
		if (request.actualBatteryCapacity() != null && request.actualBatteryCapacity() < 0) {
			ctx.status(400).result("Actual battery capacity must be non-negative or not specified");
			return;
		}

		try {
			authorizationService.requireChapterEditAccess(ctx.<List<ChapterRole>>attribute("chapterRoles"),
				request.chapterId());
			int newId = service.insertLaptop(request, ctx.attribute("accountName"));
			ctx.status(201).json(new IdResponse(newId));
		} catch (DuplicateKeyException e) {
			ctx.status(409).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/tablet",
		methods = {HttpMethod.POST},
		tags = {"Devices"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Add a new tablet to the database",
		description = "Adds a tablet with the specified attributes",
		requestBody = @OpenApiRequestBody(
			required = true,
			content = {@OpenApiContent(
				from = InsertTabletRequest.class,
				example = """
					{
					  "chapterId": 1,
					  "manufacturer": "Dell",
					  "model": "Optiplex 7010",
					  "year": 2022,
					  "status": "Not Started",
					  "includesCharger": "Included",
					  "assetId": null,
					  "cpu": null,
					  "ram": null,
					  "ramGeneration": null,
					  "storageAmount": null,
					  "storageType": null,
					  "value": null,
					  "acquisitionDate": null,
					  "recipientId": null,
					  "donorId": null,
					  "workingBattery": "Yes"
					}""")}),
		responses = {@OpenApiResponse(
			status = "201",
			description = "Tablet added successfully; returns the new asset id",
			content = {@OpenApiContent(
				from = IdResponse.class)}), @OpenApiResponse(
					status = "400",
					description = "Missing required parameters or invalid field values"),
				@OpenApiResponse(
					status = "409",
					description = "Asset ID already exists"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void insertTablet(Context ctx) {
		InsertTabletRequest request = ctx.bodyAsClass(InsertTabletRequest.class);
		if (request.chapterId() == 0 || request.manufacturer() == null || request.manufacturer().isBlank()
			|| request.model() == null || request.year() == 0 || request.status() == null
			|| request.includesCharger() == null || request.workingBattery() == null) {
			ctx.status(400).result("Missing required parameters");
			return;
		}
		if (request.ram() != null && request.ram() <= 0) {
			ctx.status(400).result("RAM amount must be positive or not specified");
			return;
		}
		if (request.storageAmount() != null && request.storageAmount() <= 0) {
			ctx.status(400).result("Storage amount must be positive or not specified");
			return;
		}
		if (request.value() != null && request.value() < 0) {
			ctx.status(400).result("Value must be non-negative or not specified");
			return;
		}
		if (request.acquisitionDate() != null && request.acquisitionDate().isAfter(java.time.LocalDate.now())) {
			ctx.status(400).result("Acquisition date cannot be in the future");
			return;
		}
		if (request.assetId() != null && request.assetId() <= 0) {
			ctx.status(400).result("Asset ID must be positive or not specified");
			return;
		}

		try {
			authorizationService.requireChapterEditAccess(ctx.<List<ChapterRole>>attribute("chapterRoles"),
				request.chapterId());
			int newId = service.insertTablet(request, ctx.attribute("accountName"));
			ctx.status(201).json(new IdResponse(newId));
		} catch (DuplicateKeyException e) {
			ctx.status(409).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/desktop/{id}",
		methods = {HttpMethod.PUT},
		tags = {"Devices"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Updates a desktop in the database",
		description = "Updates a desktop with the specified ID and attributes",
		pathParams = {@OpenApiParam(
			name = "id",
			description = "The asset ID of the desktop to update"),},
		requestBody = @OpenApiRequestBody(
			required = true,
			content = {@OpenApiContent(
				from = InsertDesktopRequest.class,
				example = """
					{
					  "chapterId": 1,
					  "manufacturer": "Dell",
					  "model": "Optiplex 7010",
					  "year": 2022,
					  "status": "Not Started",
					  "assetId": 10000,
					  "cpu": null,
					  "ram": null,
					  "ramGeneration": null,
					  "storageAmount": null,
					  "storageType": null,
					  "value": null,
					  "acquisitionDate": null,
					  "recipientId": null,
					  "donorId": null,
					  "hasWifi": null
					}""")}),
		responses = {@OpenApiResponse(
			status = "201",
			description = "Desktop updated successfully"),
				@OpenApiResponse(
					status = "400",
					description = "Missing required parameters or invalid field values"),
				@OpenApiResponse(
					status = "401",
					description = "Desktop with specified ID does not exist"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void updateDesktop(Context ctx) {
		InsertDesktopRequest request = ctx.bodyAsClass(InsertDesktopRequest.class);
		if (request.chapterId() == 0 || request.manufacturer() == null || request.manufacturer().isBlank()
			|| request.model() == null || request.year() == 0 || request.status() == null
			|| request.assetId() == null) {
			ctx.status(400).result("Missing required parameters");
			return;
		}
		if (request.ram() != null && request.ram() <= 0) {
			ctx.status(400).result("RAM amount must be positive or not specified");
			return;
		}
		if (request.storageAmount() != null && request.storageAmount() <= 0) {
			ctx.status(400).result("Storage amount must be positive or not specified");
			return;
		}
		if (request.value() != null && request.value() < 0) {
			ctx.status(400).result("Value must be non-negative or not specified");
			return;
		}
		if (request.acquisitionDate() != null && request.acquisitionDate().isAfter(java.time.LocalDate.now())) {
			ctx.status(400).result("Acquisition date cannot be in the future");
			return;
		}
		if (request.assetId() <= 0) {
			ctx.status(400).result("Asset ID must be positive");
			return;
		}

		try {
			authorizationService.requireChapterEditAccess(ctx.<List<ChapterRole>>attribute("chapterRoles"),
				request.chapterId());
			service.updateDesktop(request, ctx.attribute("accountName"),
				authorizationService.mutationChapterIds(ctx.attribute("chapterRoles"), false));
			ctx.status(201).result("Desktop updated successfully");
		} catch (DeviceNotFoundException e) {
			ctx.status(404).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/laptop/{id}",
		methods = {HttpMethod.PUT},
		tags = {"Devices"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Updates a laptop in the database",
		description = "Updates a laptop with the specified ID and attributes",
		pathParams = {@OpenApiParam(
			name = "id",
			description = "The asset ID of the laptop to update"),},
		requestBody = @OpenApiRequestBody(
			required = true,
			content = {@OpenApiContent(
				from = InsertLaptopRequest.class,
				example = """
					{
					  "chapterId": 1,
					  "manufacturer": "Dell",
					  "model": "Optiplex 7010",
					  "year": 2022,
					  "status": "Not Started",
					  "includesCharger": "Included",
					  "assetId": 10000,
					  "cpu": null,
					  "ram": null,
					  "ramGeneration": null,
					  "storageAmount": null,
					  "storageType": null,
					  "value": null,
					  "acquisitionDate": null,
					  "recipientId": null,
					  "donorId": null,
					  "designBatteryCapacity": null,
					  "actualBatteryCapacity": null
					}""")}),
		responses = {@OpenApiResponse(
			status = "201",
			description = "Laptop updated successfully"),
				@OpenApiResponse(
					status = "400",
					description = "Missing required parameters or invalid field values"),
				@OpenApiResponse(
					status = "401",
					description = "Laptop with specified ID does not exist"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void updateLaptop(Context ctx) {
		InsertLaptopRequest request = ctx.bodyAsClass(InsertLaptopRequest.class);
		if (request.chapterId() == 0 || request.manufacturer() == null || request.manufacturer().isBlank()
			|| request.model() == null || request.year() == 0 || request.status() == null
			|| request.includesCharger() == null || request.assetId() == null) {
			ctx.status(400).result("Missing required parameters");
			return;
		}
		if (request.ram() != null && request.ram() <= 0) {
			ctx.status(400).result("RAM amount must be positive or not specified");
			return;
		}
		if (request.storageAmount() != null && request.storageAmount() <= 0) {
			ctx.status(400).result("Storage amount must be positive or not specified");
			return;
		}
		if (request.value() != null && request.value() < 0) {
			ctx.status(400).result("Value must be non-negative or not specified");
			return;
		}
		if (request.acquisitionDate() != null && request.acquisitionDate().isAfter(java.time.LocalDate.now())) {
			ctx.status(400).result("Acquisition date cannot be in the future");
			return;
		}
		if (request.assetId() <= 0) {
			ctx.status(400).result("Asset ID must be positive");
			return;
		}
		if (request.designBatteryCapacity() != null && request.designBatteryCapacity() < 0) {
			ctx.status(400).result("Design battery capacity must be non-negative or not specified");
			return;
		}
		if (request.actualBatteryCapacity() != null && request.actualBatteryCapacity() < 0) {
			ctx.status(400).result("Actual battery capacity must be non-negative or not specified");
			return;
		}

		try {
			authorizationService.requireChapterEditAccess(ctx.<List<ChapterRole>>attribute("chapterRoles"),
				request.chapterId());
			service.updateLaptop(request, ctx.attribute("accountName"),
				authorizationService.mutationChapterIds(ctx.attribute("chapterRoles"), false));
			ctx.status(200).result("Laptop updated successfully");
		} catch (DeviceNotFoundException e) {
			ctx.status(404).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/tablet/{id}",
		methods = {HttpMethod.PUT},
		tags = {"Devices"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Updates a tablet in the database",
		description = "Updates a tablet with the specified ID and attributes",
		pathParams = {@OpenApiParam(
			name = "id",
			description = "The asset ID of the tablet to update"),},
		requestBody = @OpenApiRequestBody(
			required = true,
			content = {@OpenApiContent(
				from = InsertTabletRequest.class,
				example = """
					{
					  "chapterId": 1,
					  "manufacturer": "Dell",
					  "model": "Optiplex 7010",
					  "year": 2022,
					  "status": "Not Started",
					  "includesCharger": "Included",
					  "assetId": 10000,
					  "cpu": null,
					  "ram": null,
					  "ramGeneration": null,
					  "storageAmount": null,
					  "storageType": null,
					  "value": null,
					  "acquisitionDate": null,
					  "recipientId": null,
					  "donorId": null,
					  "workingBattery": "Yes"
					}""")}),
		responses = {@OpenApiResponse(
			status = "201",
			description = "Tablet updated successfully"),
				@OpenApiResponse(
					status = "400",
					description = "Missing required parameters or invalid field values"),
				@OpenApiResponse(
					status = "401",
					description = "Tablet with specified ID does not exist"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void updateTablet(Context ctx) {
		InsertTabletRequest request = ctx.bodyAsClass(InsertTabletRequest.class);
		if (request.chapterId() == 0 || request.manufacturer() == null || request.manufacturer().isBlank()
			|| request.model() == null || request.year() == 0 || request.status() == null
			|| request.includesCharger() == null || request.workingBattery() == null || request.assetId() == null) {
			ctx.status(400).result("Missing required parameters");
			return;
		}
		if (request.ram() != null && request.ram() <= 0) {
			ctx.status(400).result("RAM amount must be positive or not specified");
			return;
		}
		if (request.storageAmount() != null && request.storageAmount() <= 0) {
			ctx.status(400).result("Storage amount must be positive or not specified");
			return;
		}
		if (request.value() != null && request.value() < 0) {
			ctx.status(400).result("Value must be non-negative or not specified");
			return;
		}
		if (request.acquisitionDate() != null && request.acquisitionDate().isAfter(java.time.LocalDate.now())) {
			ctx.status(400).result("Acquisition date cannot be in the future");
			return;
		}
		if (request.assetId() <= 0) {
			ctx.status(400).result("Asset ID must be positive");
			return;
		}

		try {
			authorizationService.requireChapterEditAccess(ctx.<List<ChapterRole>>attribute("chapterRoles"),
				request.chapterId());
			service.updateTablet(request, ctx.attribute("accountName"),
				authorizationService.mutationChapterIds(ctx.attribute("chapterRoles"), false));
			ctx.status(200).result("Tablet updated successfully");
		} catch (DeviceNotFoundException e) {
			ctx.status(404).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

	@OpenApi(
		path = "/api/devices/{id}/changelog",
		methods = {HttpMethod.GET},
		tags = {"Devices"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Get the service history for a device",
		pathParams = {@OpenApiParam(
			name = "id",
			required = true,
			description = "Device ID for which to retrieve changelog")},
		responses = {@OpenApiResponse(
			status = "200",
			description = "Changelog fetched successfully",
			content = {@OpenApiContent(
				from = DeviceChangelogResponse[].class)}), @OpenApiResponse(
					status = "400",
					description = "Non-positive or non-numeric ID provided"),
				@OpenApiResponse(
					status = "404",
					description = "Device not found"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void getDeviceChangelog(Context ctx) {
		try {
			List<Integer> userChapterIds = ctx.attribute("chapterIds");
			int deviceID = Integer.parseInt(ctx.pathParam("id"));
			if (deviceID <= 0) {
				ctx.status(400).result("Device ID must be a positive integer");
				return;
			}
			DeviceChangelogResponse[] changelog = service.getDeviceChangelog(userChapterIds, deviceID);
			ctx.status(200).json(changelog);
		} catch (NumberFormatException e) {
			ctx.status(400).result("Device ID must be a positive integer");
		} catch (InvalidParameterException e) {
			ctx.status(404).result(e.getMessage());
		} catch (SQLException e) {
			ctx.status(500).result("Database error: " + e.getMessage());
		}
	}

}
