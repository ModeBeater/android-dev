package kz.kbtu.releaseflow.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.Field
import retrofit2.http.FieldMap
import retrofit2.http.FormUrlEncoded
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

/*
 * GitLab REST API v4 of a self-hosted instance (`https://<host>/api/v4/`).
 *
 * Authentication is a personal access token in the `PRIVATE-TOKEN` header (added by an
 * OkHttp interceptor, see Network.gitLabClient): `read_api` is enough for everything that
 * reads, `api` is needed to create pipelines and to play manual jobs. Starting a pipeline
 * without the `api` scope goes through a *pipeline trigger token* instead
 * (`POST /projects/:id/trigger/pipeline`), which is what the app prefers.
 *
 * `{project}` is the numeric id or the URL-encoded "group/name" path — Retrofit encodes the
 * slash of a @Path value as %2F, exactly what GitLab expects.
 */
interface GitLabApi {

    /** Needs any valid token; the cheapest "is the host and token right?" check. */
    @GET("version")
    suspend fun version(): GitLabVersionDto

    @GET("projects/{project}")
    suspend fun project(@Path("project") project: String): GitLabProjectDto

    /** Branches come sorted by name; the app re-sorts them by the date of their last commit. */
    @GET("projects/{project}/repository/branches")
    suspend fun branches(
        @Path("project") project: String,
        @Query("search") search: String? = null,
        @Query("per_page") perPage: Int = 100,
    ): List<GitLabBranchDto>

    @GET("projects/{project}/pipelines")
    suspend fun pipelines(
        @Path("project") project: String,
        @Query("ref") ref: String? = null,
        @Query("per_page") perPage: Int = 20,
        @Query("status") status: String? = null,
    ): List<GitLabPipelineDto>

    /** A file of the repository at a ref (branch, tag or sha), as plain text — `pubspec.yaml` of a given commit. */
    @GET("projects/{project}/repository/files/{path}/raw")
    suspend fun fileRaw(
        @Path("project") project: String,
        @Path("path") path: String,
        @Query("ref") ref: String,
    ): ResponseBody

    @GET("projects/{project}/pipelines/{id}")
    suspend fun pipeline(@Path("project") project: String, @Path("id") id: Long): GitLabPipelineDto

    @GET("projects/{project}/pipelines/{id}/jobs")
    suspend fun jobs(
        @Path("project") project: String,
        @Path("id") id: Long,
        @Query("per_page") perPage: Int = 100,
    ): List<GitLabJobDto>

    /** The job log, plain text (`text/plain`), hence `ResponseBody` instead of a DTO. */
    @GET("projects/{project}/jobs/{id}/trace")
    suspend fun trace(@Path("project") project: String, @Path("id") id: Long): ResponseBody

    /** Runs a manual job (needs the `api` scope → 403 with `read_api`). */
    @POST("projects/{project}/jobs/{id}/play")
    suspend fun play(@Path("project") project: String, @Path("id") id: Long): GitLabJobDto

    /**
     * Starts a pipeline with a trigger token (no personal token needed). Variables are sent
     * as form fields named `variables[NAME]` — [FieldMap] keys carry the brackets.
     */
    @FormUrlEncoded
    @POST("projects/{project}/trigger/pipeline")
    suspend fun trigger(
        @Path("project") project: String,
        @Field("token") token: String,
        @Field("ref") ref: String,
        @FieldMap variables: Map<String, String> = emptyMap(),
    ): GitLabPipelineDto

    /** Starts a pipeline with the personal token (needs the `api` scope). */
    @POST("projects/{project}/pipeline")
    suspend fun createPipeline(@Path("project") project: String, @Body body: CreatePipelineRequest): GitLabPipelineDto
}

@Serializable
data class CreatePipelineRequest(val ref: String, val variables: List<PipelineVariable> = emptyList())

@Serializable
data class PipelineVariable(val key: String, val value: String)

// ---- DTOs: GitLab's snake_case fields, only the ones the app reads ---------------------

@Serializable
data class GitLabVersionDto(val version: String, val revision: String = "")

@Serializable
data class GitLabProjectDto(
    val id: Long,
    val name: String,
    @SerialName("path_with_namespace") val pathWithNamespace: String,
    @SerialName("web_url") val webUrl: String,
    @SerialName("default_branch") val defaultBranch: String? = null,
)

@Serializable
data class GitLabBranchDto(
    val name: String,
    val default: Boolean = false,
    val protected: Boolean = false,
    val commit: GitLabCommitDto? = null,
)

@Serializable
data class GitLabCommitDto(
    @SerialName("short_id") val shortId: String = "",
    val title: String = "",
    @SerialName("committed_date") val committedDate: String? = null,
    @SerialName("author_name") val authorName: String? = null,
)

@Serializable
data class GitLabPipelineDto(
    val id: Long,
    val iid: Long = 0,
    val status: String,
    val ref: String = "",
    val sha: String = "",
    val source: String? = null,
    @SerialName("web_url") val webUrl: String = "",
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    val duration: Int? = null,
)

@Serializable
data class GitLabJobDto(
    val id: Long,
    val name: String,
    val stage: String = "",
    val status: String,
    @SerialName("web_url") val webUrl: String? = null,
    val duration: Double? = null,
    @SerialName("allow_failure") val allowFailure: Boolean = false,
    @SerialName("failure_reason") val failureReason: String? = null,
    @SerialName("started_at") val startedAt: String? = null,
    @SerialName("finished_at") val finishedAt: String? = null,
)
