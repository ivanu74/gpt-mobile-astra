package dev.chungjungsoo.gptmobile.data.model

import dev.chungjungsoo.gptmobile.data.ModelConstants
import dev.chungjungsoo.gptmobile.data.database.entity.PlatformV2
import org.junit.Assert.assertThrows
import org.junit.Test

class DocumentRequestTest {
    private val profile = PlatformV2(
        name = "OpenAI",
        compatibleType = ClientType.OPENAI,
        model = ModelConstants.OPENAI_DEFAULT_MODEL,
        apiUrl = ModelConstants.OPENAI_API_URL
    )
    private val pdf = ChatAttachment("pdf", "pdf", "brief.PDF", "application/pdf", 10L)
    private val image = ChatAttachment("jpg", "jpg", "photo.jpg", "image/jpeg", 25L)

    @Test
    fun budgetIncludesImagesAndPreviousDocuments() {
        val tail = pdf.copy(sizeBytes = AstraDocuments.MAX_BYTES - 35L)
        AstraDocuments.validateRequest(listOf(pdf, image, tail), profile)
        assertThrows(IllegalStateException::class.java) {
            AstraDocuments.validateRequest(listOf(pdf, image, tail.copy(sizeBytes = tail.sizeBytes + 1)), profile)
        }
    }

    @Test
    fun rejectMissingOrOverflowingSizes() {
        for (size in listOf(-1L, 0L, Long.MAX_VALUE)) {
            assertThrows(IllegalStateException::class.java) {
                AstraDocuments.validateRequest(listOf(pdf, pdf.copy(sizeBytes = size)), profile)
            }
        }
    }

    @Test
    fun rejectDocumentsButKeepImageOnlyRequestsOnOtherEndpoints() {
        val proxy = profile.copy(apiUrl = "https://api.openai.com.example.org/v1/")
        val other = profile.copy(compatibleType = ClientType.GOOGLE)
        for (provider in listOf(proxy, other)) {
            AstraDocuments.validateRequest(listOf(image), provider)
            assertThrows(IllegalStateException::class.java) {
                AstraDocuments.validateRequest(listOf(image, pdf), provider)
            }
        }
    }
}
