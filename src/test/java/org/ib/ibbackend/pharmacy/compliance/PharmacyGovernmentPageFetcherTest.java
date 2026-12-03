package org.ib.ibbackend.pharmacy.compliance;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PharmacyGovernmentPageFetcherTest {
    @Test
    void normalizesVisibleTextAndIgnoresScriptsAndStyles() {
        String text = PharmacyGovernmentPageFetcher.normalizePageText(
                "<html><style>.x { color: red }</style><body><h1>Drug&nbsp;notice</h1>"
                        + "<script>randomCounter++</script><p>Batch &amp; expiry</p></body></html>");

        assertEquals("Drug notice Batch & expiry", text);
    }
}
