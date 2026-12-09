package com.forge.studio.data.remote.github

import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Query

interface GitHubRetrofitService {

    @GET("repos/{owner}/{repo}")
    suspend fun getRepository(
        @Header("Authorization") authHeader: String?,
        @Path("owner") owner: String,
        @Path("repo") repo: String
    ): GitHubRepoResponse

    @GET("repos/{owner}/{repo}/git/trees/{treeSha}")
    suspend fun getGitTree(
        @Header("Authorization") authHeader: String?,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Path("treeSha") treeSha: String,
        @Query("recursive") recursive: Int = 1
    ): GitHubGitTreeResponse

    @GET("repos/{owner}/{repo}/git/blobs/{blobSha}")
    suspend fun getBlob(
        @Header("Authorization") authHeader: String?,
        @Path("owner") owner: String,
        @Path("repo") repo: String,
        @Path("blobSha") blobSha: String
    ): GitHubBlobResponse

    @GET("repos/{owner}/{repo}/actions/secrets")
    suspend fun listRepoSecrets(
        @Header("Authorization") authHeader: String,
        @Path("owner") owner: String,
        @Path("repo") repo: String
    ): GitHubSecretsListResponse
}
