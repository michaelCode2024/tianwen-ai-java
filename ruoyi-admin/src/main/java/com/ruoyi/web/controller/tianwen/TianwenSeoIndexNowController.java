package com.ruoyi.web.controller.tianwen;

import com.ruoyi.common.annotation.Anonymous;
import com.ruoyi.tianwen.service.impl.TianwenSeoIndexNowService;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * IndexNow 密钥验证文件端点（对应 keyLocation: https://sports.kitspry.com/indexnow-key.txt）。
 */
@Anonymous
@RestController
public class TianwenSeoIndexNowController {

    @Autowired
    private TianwenSeoIndexNowService indexNowService;

    @GetMapping(value = "/indexnow-key.txt", produces = MediaType.TEXT_PLAIN_VALUE)
    public ResponseEntity<String> indexNowKeyFile() {
        String key = indexNowService.getIndexNowKey();
        if (key.isEmpty()) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body("");
        }
        return ResponseEntity.ok(key);
    }
}
