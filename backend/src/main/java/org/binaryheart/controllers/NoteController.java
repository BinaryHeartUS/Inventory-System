package org.binaryheart.controllers;

import static io.javalin.apibuilder.ApiBuilder.get;
import static io.javalin.apibuilder.ApiBuilder.post;
import static io.javalin.apibuilder.ApiBuilder.put;

import com.google.inject.Inject;
import io.javalin.http.Context;
import io.javalin.http.UnauthorizedResponse;
import io.javalin.openapi.*;
import java.sql.SQLException;
import java.util.List;
import org.binaryheart.auth.AppRole;
import org.binaryheart.models.ChapterRole;
import org.binaryheart.requests.PostNoteRequest;
import org.binaryheart.responses.NoteResponse;
import org.binaryheart.services.AuthorizationService;
import org.binaryheart.services.NoteService;

public class NoteController {

	private final NoteService service;
	private final AuthorizationService authorizationService;

	@Inject
	public NoteController(NoteService service, AuthorizationService authorizationService) {
		this.service = service;
		this.authorizationService = authorizationService;
	}

	public void registerRoutes() {
		post("/{id}/notes", this::postNote, AppRole.AUTHENTICATED);
		get("/{id}/notes", this::getNotes, AppRole.AUTHENTICATED);
		put("/{id}/notes/{noteId}", this::updateNote, AppRole.AUTHENTICATED);
	}

	@OpenApi(
		path = "/api/assets/{id}/notes",
		methods = {HttpMethod.POST},
		tags = {"Assets"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Add a new note to an asset with the given ID",
		requestBody = @OpenApiRequestBody(
			required = true,
			content = {@OpenApiContent(
				from = PostNoteRequest.class,
				example = """
					{
					    "text": "New Note"
					}
					""")}),
		pathParams = {@OpenApiParam(
			name = "id",
			description = "The unique ID of the asset to which the new note will be assigned")},
		responses = {@OpenApiResponse(
			status = "200",
			description = "Note added successfully",
			content = {@OpenApiContent(
				from = NoteResponse.class)}), @OpenApiResponse(
					status = "400",
					description = "Missing required parameters"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void postNote(Context ctx) {
		PostNoteRequest body = ctx.bodyAsClass(PostNoteRequest.class);
		if (body.text() == null || body.text().isEmpty()) {
			ctx.status(400).result("Missing required parameter(s)");
			return;
		}
		try {
			int assetId = Integer.parseInt(ctx.pathParam("id"));
			requireEditAccess(ctx, assetId);
			Integer authorId = ctx.attribute("accountId");
			String authorName = ctx.attribute("accountName");
			if (authorId == null || authorName == null || authorName.isBlank()) {
				throw new UnauthorizedResponse("Missing account identity");
			}
			NoteResponse res = service.addNote(assetId, authorId, authorName, body.text());
			ctx.status(200).json(res);
		} catch (SQLException e) {
			ctx.status(500).result("Database error: ".concat(e.getMessage()));
		}
	}

	@OpenApi(
		path = "/api/assets/{id}/notes",
		methods = {HttpMethod.GET},
		tags = {"Assets"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Get a list of notes belonging to a given asset",
		pathParams = {@OpenApiParam(
			name = "id",
			description = "The unique ID of the asset whose notes will be retrieved")},
		responses = {@OpenApiResponse(
			status = "200",
			description = "Notes fetched successfully",
			content = {@OpenApiContent(
				from = NoteResponse[].class)}), @OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void getNotes(Context ctx) {
		try {
			int assetId = Integer.parseInt(ctx.pathParam("id"));
			requireReadAccess(ctx, assetId);
			NoteResponse[] res = service.getNotes(assetId);
			ctx.status(200).json(res);
		} catch (SQLException e) {
			ctx.status(500).result("Database error: ".concat(e.getMessage()));
			e.printStackTrace();
			return;
		}
	}

	@OpenApi(
		path = "/api/assets/{id}/notes/{noteId}",
		methods = {HttpMethod.PUT},
		tags = {"Assets"},
		security = {@OpenApiSecurity(
			name = "BearerAuth")},
		summary = "Update a note belonging to an asset",
		requestBody = @OpenApiRequestBody(
			required = true,
			content = {@OpenApiContent(
				from = PostNoteRequest.class,
				example = """
					{
					    "text": "Updated Note"
					}
					""")}),
		pathParams = {@OpenApiParam(
			name = "id",
			description = "The unique ID of the asset"),
				@OpenApiParam(
					name = "noteId",
					description = "The unique ID of the note to update")},
		responses = {@OpenApiResponse(
			status = "201",
			description = "Note updated successfully"),
				@OpenApiResponse(
					status = "400",
					description = "Missing required parameters"),
				@OpenApiResponse(
					status = "500",
					description = "Database error")})
	public void updateNote(Context ctx) {
		PostNoteRequest body = ctx.bodyAsClass(PostNoteRequest.class);
		if (body.text() == null || body.text().isEmpty()) {
			ctx.status(400).result("Missing required parameter(s)");
			return;
		}
		try {
			int assetId = Integer.parseInt(ctx.pathParam("id"));
			int noteId = Integer.parseInt(ctx.pathParam("noteId"));
			requireEditAccess(ctx, assetId);
			service.updateNote(assetId, noteId, body.text());
			ctx.status(201).result("Note updated successfully");
		} catch (SQLException e) {
			ctx.status(500).result("Database error: ".concat(e.getMessage()));
		}
	}

	private void requireEditAccess(Context ctx, int assetId) throws SQLException {
		List<ChapterRole> chapterRoles = ctx.attribute("chapterRoles");
		if ("Misc".equals(service.getAssetType(assetId))) {
			authorizationService.requireInventoryEditAccess(chapterRoles);
		} else {
			authorizationService.requireChapterEditAccess(chapterRoles, service.getAssetChapterId(assetId));
		}
	}

	private void requireReadAccess(Context ctx, int assetId) throws SQLException {
		if (!"Misc".equals(service.getAssetType(assetId))) {
			authorizationService.requireChapterReadAccess(ctx.<List<ChapterRole>>attribute("chapterRoles"),
				service.getAssetChapterId(assetId));
		}
	}
}
