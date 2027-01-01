package dev.chungjungsoo.gptmobile.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.chungjungsoo.gptmobile.R
import dev.chungjungsoo.gptmobile.data.agent.tool.AgentToolResolver
import dev.chungjungsoo.gptmobile.data.context.ContextBuilder
import dev.chungjungsoo.gptmobile.data.context.HttpRemoteContextWindowLookup
import dev.chungjungsoo.gptmobile.data.context.ModelCapacityCache
import dev.chungjungsoo.gptmobile.data.context.RoomCompactionStore
import dev.chungjungsoo.gptmobile.data.database.dao.AgentPersistenceDao
import dev.chungjungsoo.gptmobile.data.database.dao.AgentRunDao
import dev.chungjungsoo.gptmobile.data.database.dao.ChatPlatformModelV2Dao
import dev.chungjungsoo.gptmobile.data.database.dao.ChatRoomDao
import dev.chungjungsoo.gptmobile.data.database.dao.ChatRoomV2Dao
import dev.chungjungsoo.gptmobile.data.database.dao.CompactionDao
import dev.chungjungsoo.gptmobile.data.database.dao.MessageDao
import dev.chungjungsoo.gptmobile.data.database.dao.MessageV2Dao
import dev.chungjungsoo.gptmobile.data.datastore.AgentLimitStore
import dev.chungjungsoo.gptmobile.data.datastore.AstraFastModeStore
import dev.chungjungsoo.gptmobile.data.datastore.VerbosityStore
import dev.chungjungsoo.gptmobile.data.datastore.WebSearchStore
import dev.chungjungsoo.gptmobile.data.localmodel.LocalModelReplacementCoordinator
import dev.chungjungsoo.gptmobile.data.localruntime.LocalRuntime
import dev.chungjungsoo.gptmobile.data.network.AnthropicAPI
import dev.chungjungsoo.gptmobile.data.network.GoogleAPI
import dev.chungjungsoo.gptmobile.data.network.GroqAPI
import dev.chungjungsoo.gptmobile.data.network.NetworkClient
import dev.chungjungsoo.gptmobile.data.network.OpenAIAPI
import dev.chungjungsoo.gptmobile.data.repository.AstraChatApi
import dev.chungjungsoo.gptmobile.data.repository.AstraChatRepository
import dev.chungjungsoo.gptmobile.data.repository.AttachmentUploadCoordinator
import dev.chungjungsoo.gptmobile.data.repository.ChatRepository
import dev.chungjungsoo.gptmobile.data.repository.ChatRepositoryImpl
import dev.chungjungsoo.gptmobile.data.repository.LocalModelRepository
import dev.chungjungsoo.gptmobile.data.repository.ModelCatalogRepository
import dev.chungjungsoo.gptmobile.data.repository.SettingRepository
import dev.chungjungsoo.gptmobile.data.repository.ToolErrorLog
import dev.chungjungsoo.gptmobile.data.repository.ToolEventRecorder
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object ChatRepositoryModule {

    @Provides
    @Singleton
    fun provideChatRepository(
        @ApplicationContext context: Context,
        chatRoomDao: ChatRoomDao,
        messageDao: MessageDao,
        chatRoomV2Dao: ChatRoomV2Dao,
        messageV2Dao: MessageV2Dao,
        chatPlatformModelV2Dao: ChatPlatformModelV2Dao,
        agentPersistenceDao: AgentPersistenceDao,
        agentRunDao: AgentRunDao,
        settingRepository: SettingRepository,
        openAIAPI: OpenAIAPI,
        groqAPI: GroqAPI,
        anthropicAPI: AnthropicAPI,
        googleAPI: GoogleAPI,
        attachmentUploadCoordinator: AttachmentUploadCoordinator,
        contextBuilder: ContextBuilder,
        agentToolResolver: AgentToolResolver,
        toolEventRecorder: ToolEventRecorder,
        localRuntime: LocalRuntime,
        localModelRepository: LocalModelRepository,
        modelCatalogRepository: ModelCatalogRepository,
        @DeviceSocModel
        deviceSocModel: String,
        compactionDao: CompactionDao,
        networkClient: NetworkClient,
        localModelReplacementCoordinator: LocalModelReplacementCoordinator,
        modelCapacityCache: ModelCapacityCache,
        fastModeStore: AstraFastModeStore,
        webSearchStore: WebSearchStore,
        agentLimitStore: AgentLimitStore,
        toolErrorLog: ToolErrorLog,
        verbosityStore: VerbosityStore
    ): ChatRepository = AstraChatRepository(
        ChatRepositoryImpl(
            context,
            chatRoomDao,
            messageDao,
            chatRoomV2Dao,
            messageV2Dao,
            chatPlatformModelV2Dao,
            agentPersistenceDao,
            agentRunDao,
            settingRepository,
            AstraChatApi(openAIAPI, fastModeStore) { failure ->
                toolErrorLog.record(failure)
                context.getString(if (failure.conflict) R.string.astra_arguments_conflict else R.string.astra_call_validation_error)
            },
            groqAPI,
            anthropicAPI,
            googleAPI,
            attachmentUploadCoordinator,
            contextBuilder,
            agentToolResolver,
            toolEventRecorder,
            localRuntime,
            localModelRepository,
            modelCatalogRepository,
            deviceSocModel,
            RoomCompactionStore(compactionDao),
            HttpRemoteContextWindowLookup(networkClient),
            localModelReplacementCoordinator,
            modelCapacityCache,
            webSearchStore,
            agentLimitStore,
            toolErrorLog
        ),
        context,
        verbosityStore
    )
}
