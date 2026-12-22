package dev.gautomation.server.config;

import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** Serve a pasta docs/ do projeto em /docs, para a documentação ler os dados reais da API. */
@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final GameProperties props;

    public WebConfig(GameProperties props) {
        this.props = props;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        String location = props.docsPath().toAbsolutePath().toUri().toString();
        if (!location.endsWith("/")) location += "/";
        registry.addResourceHandler("/docs/**").addResourceLocations(location);
    }
}
