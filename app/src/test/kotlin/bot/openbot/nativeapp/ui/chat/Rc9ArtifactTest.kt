package bot.openbot.nativeapp.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

class Rc9ArtifactTest {
    @Test fun saveTitleBecomesArtifactCardModel() {
        val model = artifactFileModel("Dusky-s Test Card.html", "text/html")
        assertEquals("Dusky s Test Card", model.displayName)
        assertEquals("Dusky-s Test Card.html", model.fileName)
        assertEquals("HTML artifact", model.typeLabel)
        assertEquals("Report", artifactFileModel("Save Report.pdf").displayName)
        assertEquals("PDF document", artifactFileModel("Save Report.pdf").typeLabel)
        assertEquals("Attachment", artifactFileModel(null).displayName)
    }
}
