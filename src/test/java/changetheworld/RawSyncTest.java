package changetheworld;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class RawSyncTest {
  @Test
  void buildsRawResponseFromInlineFields() {
    assertEquals("HTTP/1.1 201 Created\r\nContent-Type: application/json\r\nX-A: 1\r\n"
            + "Content-Length: 8\r\n\r\n{\"é\":1}",
        MainPanel.withBody("", "{\"é\":1}", "application/json", 201,
            "X-A: 1\nContent-Length: 99\ncontent-type: text/html"));
  }

  @Test
  void keepsRawHeadersAndReplacesBodyAndLength() {
    assertEquals("HTTP/1.1 404 Not Found\r\nX-B: 2\r\nContent-Length: 3\r\n\r\nnew",
        MainPanel.withBody("HTTP/1.1 404 Not Found\r\nX-B: 2\r\ncontent-length: 10\r\n\r\nold body!!",
            "new", "", 200, ""));
    assertEquals("HTTP/1.1 200 OK\r\nX-C: 3\r\nContent-Length: 2\r\n\r\nhi",
        MainPanel.withBody("HTTP/1.1 200 OK\r\nX-C: 3\r\n\r\n", "hi", "", 200, ""));
  }
}
