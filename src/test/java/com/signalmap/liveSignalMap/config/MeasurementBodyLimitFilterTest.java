package com.signalmap.liveSignalMap.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.fail;

class MeasurementBodyLimitFilterTest {

    @ParameterizedTest
    @CsvSource({"-1, 17", "1, 17", "17, 0"})
    void rejectsWithoutReadingBeyondLimitPlusOne(long declaredLength, int expectedBytesRead) throws Exception {
        var stream = new CountingStream(expectedBytesRead);
        var request = new MockHttpServletRequest("POST", "/api/v2/measurements/mobile") {
            @Override
            public long getContentLengthLong() {
                return declaredLength;
            }

            @Override
            public ServletInputStream getInputStream() {
                if (expectedBytesRead == 0) {
                    fail("Declared overflow must be rejected before opening the input stream");
                }
                return stream;
            }
        };
        var response = new MockHttpServletResponse();
        var filter = new MeasurementBodyLimitFilter(new RequestLimitsProperties(16, 4, 5), new ObjectMapper());

        filter.doFilter(request, response, (req, res) -> fail("Oversize request reached MVC"));

        assertThat(stream.bytesRead).isEqualTo(expectedBytesRead);
        assertThat(response.getStatus()).isEqualTo(413);
        assertThat(response.getContentAsString()).isEqualTo("{\"code\":\"PAYLOAD_TOO_LARGE\"}");
    }

    private static class CountingStream extends ServletInputStream {
        private final int maximumReads;
        private int bytesRead;

        CountingStream(int maximumReads) {
            this.maximumReads = maximumReads;
        }

        @Override
        public int read() {
            if (++bytesRead > maximumReads) {
                fail("Read past the byte budget");
            }
            return ' ';
        }

        @Override
        public boolean isFinished() {
            return false;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener listener) {
            throw new UnsupportedOperationException();
        }
    }
}
