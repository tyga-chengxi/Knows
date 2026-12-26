package com.ruoyi.knows.contract;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.security.SecurityScheme;
import io.swagger.v3.oas.models.tags.Tag;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * M3 确定性 OpenAPI 排序定制器：对 paths、tags、schemas 与 securitySchemes 按字典序稳定排序，
 * 消除跨环境/跨启动顺序导致的 OpenAPI 导出抖动。
 */
@Component
public class OpenApiDeterministicCustomizer implements OpenApiCustomizer {

    @Override
    public void customise(OpenAPI openApi) {
        if (openApi == null) {
            return;
        }
        sortPaths(openApi);
        sortTags(openApi);
        sortComponents(openApi.getComponents());
    }

    private static void sortPaths(OpenAPI openApi) {
        Paths raw = openApi.getPaths();
        if (raw == null || raw.isEmpty()) {
            return;
        }
        TreeMap<String, PathItem> sorted = new TreeMap<>(raw);
        Paths ordered = new Paths();
        for (Map.Entry<String, PathItem> entry : sorted.entrySet()) {
            ordered.addPathItem(entry.getKey(), entry.getValue());
        }
        openApi.setPaths(ordered);
    }

    private static void sortTags(OpenAPI openApi) {
        List<Tag> tags = openApi.getTags();
        if (tags == null || tags.size() <= 1) {
            return;
        }
        List<Tag> copy = new ArrayList<>(tags);
        copy.sort(Comparator.comparing(t -> t == null || t.getName() == null ? "" : t.getName()));
        openApi.setTags(copy);
    }

    @SuppressWarnings("rawtypes")
    private static void sortComponents(Components components) {
        if (components == null) {
            return;
        }
        Map<String, Schema> schemas = components.getSchemas();
        if (schemas != null && !schemas.isEmpty()) {
            Map<String, Schema> orderedSchemas = new LinkedHashMap<>();
            new TreeMap<>(schemas).forEach((k, v) -> {
                sortSchemaProperties(v);
                orderedSchemas.put(k, v);
            });
            components.setSchemas(orderedSchemas);
        }
        Map<String, SecurityScheme> schemes = components.getSecuritySchemes();
        if (schemes != null && !schemes.isEmpty()) {
            components.setSecuritySchemes(new LinkedHashMap<>(new TreeMap<>(schemes)));
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void sortSchemaProperties(Schema schema) {
        if (schema == null || schema.getProperties() == null || schema.getProperties().isEmpty()) {
            return;
        }
        Map<String, Schema> ordered = new LinkedHashMap<>(new TreeMap<>(schema.getProperties()));
        schema.setProperties(ordered);
    }
}
