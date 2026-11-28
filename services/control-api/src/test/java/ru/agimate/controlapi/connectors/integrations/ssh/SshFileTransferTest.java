package ru.agimate.controlapi.connectors.integrations.ssh;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import ru.agimate.controlapi.connectors.core.ConnectorException;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@DisplayName("SshFileTransfer — время, путь, имя и MIME переноса")
class SshFileTransferTest {

    @Nested
    @DisplayName("время")
    class Timeout {

        @Test
        @DisplayName("по умолчанию 300 секунд")
        void defaultIsThreeHundred() {
            assertEquals(300, SshFileTransfer.timeoutSeconds(null));
        }

        @Test
        @DisplayName("число и числовая строка принимаются")
        void numbersAreAccepted() {
            assertEquals(120, SshFileTransfer.timeoutSeconds(120));
            assertEquals(1800, SshFileTransfer.timeoutSeconds("1800"));
        }

        @Test
        @DisplayName("ноль, слишком большое и дробное отклоняются")
        void outOfRangeIsRejected() {
            assertThrows(ConnectorException.class, () -> SshFileTransfer.timeoutSeconds(0));
            assertThrows(ConnectorException.class, () -> SshFileTransfer.timeoutSeconds(1801));
            assertThrows(ConnectorException.class, () -> SshFileTransfer.timeoutSeconds("1.5"));
        }
    }

    @Nested
    @DisplayName("путь и имя")
    class PathsAndNames {

        @Test
        @DisplayName("пустой путь отклоняется")
        void blankPathIsRejected() {
            assertThrows(ConnectorException.class, () -> SshFileTransfer.requireRemotePath(null));
            assertThrows(ConnectorException.class, () -> SshFileTransfer.requireRemotePath("  "));
        }

        @Test
        @DisplayName("~ не поддерживается и отклоняется с подсказкой")
        void tildeIsRejected() {
            ConnectorException e = assertThrows(ConnectorException.class,
                    () -> SshFileTransfer.requireRemotePath("~/app.log"));
            assertEquals(true, e.getMessage().contains("absolute path"));
        }

        @Test
        @DisplayName("путь передаётся verbatim")
        void pathIsVerbatim() {
            assertEquals("/srv/my file.txt", SshFileTransfer.requireRemotePath("/srv/my file.txt"));
        }

        @Test
        @DisplayName("имя по умолчанию — последний сегмент пути")
        void nameFallsBackToBasename() {
            assertEquals("app.log", SshFileTransfer.nameFor("/srv/logs/app.log", null));
            assertEquals("app.log", SshFileTransfer.nameFor("app.log", " "));
        }

        @Test
        @DisplayName("явное имя выигрывает")
        void explicitNameWins() {
            assertEquals("report.txt", SshFileTransfer.nameFor("/srv/x", "report.txt"));
        }

        @Test
        @DisplayName("у пути с завершающим слэшем имени нет")
        void trailingSlashHasNoBasename() {
            assertNull(SshFileTransfer.nameFor("/srv/logs/", null));
        }
    }

    @Nested
    @DisplayName("MIME")
    class Mime {

        @Test
        @DisplayName("известное расширение выигрывает у проверки префикса")
        void knownExtensionWins() {
            assertEquals("application/json", SshFileTransfer.mimeFor("/srv/data.json", "dump.bin",
                    new byte[]{0, 1}));
        }

        @Test
        @DisplayName("расширение name используется, когда у пути его нет")
        void nameExtensionUsedWhenPathHasNone() {
            assertEquals("application/json", SshFileTransfer.mimeFor("/srv/data", "dump.json", new byte[]{0}));
        }

        @Test
        @DisplayName("текст без расширения определяется по префиксу")
        void extensionlessUtf8IsText() {
            assertEquals("text/plain", SshFileTransfer.mimeFor("/etc/nginx.conf", null,
                    "server { listen 80; }".getBytes(StandardCharsets.UTF_8)));
        }

        @Test
        @DisplayName("бинарь без расширения — octet-stream")
        void extensionlessBinaryIsOctetStream() {
            assertEquals("application/octet-stream", SshFileTransfer.mimeFor("/srv/blob", null, new byte[]{0, 1, 2}));
        }

        @Test
        @DisplayName("повреждённый UTF-8 — octet-stream")
        void invalidUtf8IsOctetStream() {
            assertEquals("application/octet-stream", SshFileTransfer.mimeFor("/srv/blob", null,
                    new byte[]{(byte) 0xC3, 0x28}));
        }

        @Test
        @DisplayName("svg — image/svg+xml, а не текст")
        void svgIsImage() {
            assertEquals("image/svg+xml", SshFileTransfer.mimeFor("/srv/icon.svg", null, new byte[]{0}));
        }
    }
}
