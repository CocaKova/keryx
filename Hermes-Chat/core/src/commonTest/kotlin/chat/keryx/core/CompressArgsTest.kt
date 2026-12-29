package chat.keryx.core

import chat.keryx.core.model.CompressArgs
import kotlin.test.Test
import kotlin.test.assertEquals

class CompressArgsTest {
    @Test fun plainTextIsTheFocus() =
        assertEquals(CompressArgs("rivers and lakes"), CompressArgs.parse(" rivers and lakes "))

    @Test fun hereWithACountKeepsThatMany() =
        assertEquals(CompressArgs("", partial = true, keepLast = 2), CompressArgs.parse("here 2"))

    @Test fun hereAloneLeavesTheCountToHermes() =
        assertEquals(CompressArgs("rivers", partial = true), CompressArgs.parse("here rivers"))

    @Test fun previewIsAFlagNotAWord() =
        assertEquals(CompressArgs("rivers", preview = true, partial = true, keepLast = 1), CompressArgs.parse("--preview here 1 rivers"))

    @Test fun emptyIsEmpty() = assertEquals(CompressArgs(""), CompressArgs.parse(""))
}
