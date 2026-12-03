package kr.tna.common.config;

import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import org.flywaydb.core.api.FlywayException;
import org.flywaydb.core.api.ResourceProvider;
import org.flywaydb.core.api.resource.LoadableResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

final class CodexV51Resources implements ResourceProvider {
    static final String APPLIED_SCRIPT = "V51__organization_master_data.sql";
    private static final String CLAUDE_SCRIPT = "V51__organization_tree_jobs_legal_entity.sql";
    private final Map<String, LoadableResource> scripts = new LinkedHashMap<>();

    CodexV51Resources() {
        var resolver = new PathMatchingResourcePatternResolver();
        try {
            for (var resource : resolver.getResources("classpath*:db/migration/**/*.sql")) {
                if (!CLAUDE_SCRIPT.equals(resource.getFilename())) {
                    add(resource);
                }
            }
            for (var resource : resolver.getResources("classpath*:db/migration-codex-v51/*.sql")) {
                add(resource);
            }
        } catch (IOException error) {
            throw new FlywayException("V51 호환 마이그레이션을 읽을 수 없습니다.", error);
        }
    }

    private void add(Resource resource) {
        var script = new SqlResource(resource);
        if (scripts.putIfAbsent(script.getFilename(), script) != null) {
            throw new FlywayException("중복된 마이그레이션 파일: " + script.getFilename());
        }
    }

    @Override public LoadableResource getResource(String name) {
        return scripts.get(name);
    }

    @Override public Collection<LoadableResource> getResources(String prefix, String[] suffixes) {
        var selected = new ArrayList<LoadableResource>();
        for (var script : scripts.values()) {
            String name = script.getFilename();
            if (name.startsWith(prefix) && (suffixes.length == 0 || Arrays.stream(suffixes).anyMatch(name::endsWith))) {
                selected.add(script);
            }
        }
        return selected;
    }

    private static final class SqlResource extends LoadableResource {
        private final Resource source;

        SqlResource(Resource source) { this.source = source; }

        @Override public Reader read() {
            try {
                return new InputStreamReader(source.getInputStream(), StandardCharsets.UTF_8);
            } catch (IOException error) {
                throw new FlywayException("마이그레이션 파일을 열 수 없습니다: " + getFilename(), error);
            }
        }
        @Override public String getFilename() { return source.getFilename(); }
        @Override public String getRelativePath() { return getFilename(); }
        @Override public String getAbsolutePath() { return source.getDescription(); }
        @Override public String getAbsolutePathOnDisk() { return getAbsolutePath(); }
    }
}
