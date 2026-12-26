package com.genshin.kb;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * W1 唯一在线服务进程（8081）。
 * 三个启动类各自用 scanBasePackages 精确控制组件扫描，避免 P1 启用 kb-ingest 时误加载 Web 层。
 */
@SpringBootApplication(scanBasePackages = "com.genshin.kb")
@ConfigurationPropertiesScan("com.genshin.kb")
public class KbApplication {
    public static void main(String[] args) {
        SpringApplication.run(KbApplication.class, args);
    }
}
