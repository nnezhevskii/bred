package org.nnezh

import org.junit.jupiter.api.Test
import java.nio.file.Files
import java.nio.file.Path

class Example3acSemanticTest {
   @Test
   fun `deployment health radar example is semantically valid after template instantiation`() {
       assertNoSemanticDiagnosticsAfterTemplateInstantiation(exampleSource())
   }

   private fun exampleSource(): String =
       Files.readString(Path.of("stdlib.bred")) + "\n" + Files.readString(Path.of("test-fixtures/deploymentHealthRadar.bred"))
}
