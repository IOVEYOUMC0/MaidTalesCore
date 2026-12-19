package io.github.tlm.converter;

import io.github.tlm.converter.content.CeTextStylesTest;
import io.github.tlm.converter.content.ContentLayoutTest;
import io.github.tlm.converter.convert.YsmParserExportConverterTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

final class ConverterRegressionTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void convertsYsmParserExports() throws Exception {
        YsmParserExportConverterTest.main(new String[]{temporaryDirectory.resolve("ysm").toString()});
    }

    @Test
    void validatesContentLayout() throws Exception {
        ContentLayoutTest.main(new String[]{temporaryDirectory.resolve("layout").toString()});
    }

    @Test
    void validatesTextStyles() throws Exception {
        CeTextStylesTest.main(new String[]{temporaryDirectory.resolve("text").toString()});
    }
}
