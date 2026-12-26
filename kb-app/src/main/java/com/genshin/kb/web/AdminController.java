package com.genshin.kb.web;

import com.genshin.kb.ingest.IndexingService;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** P0 同步入库入口（§9.1）；本地/内网开放 */
@RestController
@RequestMapping("/api/v1/admin")
public class AdminController {
    private final IndexingService indexingService;

    public AdminController(IndexingService indexingService) {
        this.indexingService = indexingService;
    }

    @PostMapping("/ingest")
    public IndexingService.IngestResult ingest() {
        return indexingService.replaceBySourceFile();
    }
}
