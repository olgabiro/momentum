package com.olgabiro.momentum;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
        "knowledge.ingest-on-startup=false",
        "knowledge.vault-path=${java.io.tmpdir}"
})
class MomentumApplicationTests {

    @Test
    void contextLoads() {
    }

}
