package ru.study.rates.adapter;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.time.LocalDate;
import org.springframework.core.io.ResourceLoader;
import ru.study.rates.domain.SourceException;
import ru.study.rates.domain.port.RateSource;
import ru.study.rates.model.RateSnapshot;

public final class FileRateSource implements RateSource {
    private final ResourceLoader resources;
    private final ObjectMapper mapper;
    private final String directory;
    public FileRateSource(ResourceLoader resources, ObjectMapper mapper, String directory) {
        if (!(directory.startsWith("classpath:") || directory.startsWith("file:"))) {
            throw new IllegalArgumentException("collector.file-directory: нужен classpath: или file:");
        }
        this.resources = resources;
        this.mapper = mapper;
        this.directory = directory.endsWith("/") ? directory : directory + "/";
    }
    @Override public Snapshots load(LocalDate date) {
        return new Snapshots(read(date), read(date.minusDays(1)));
    }
    private RateSnapshot read(LocalDate date) {
        // Имя файла формируется только из LocalDate, пользователь не передаёт путь.
        try (var input = resources.getResource(directory + date + ".json").getInputStream()) {
            byte[] data = input.readNBytes(2 * 1024 * 1024 + 1);
            if (data.length > 2 * 1024 * 1024) throw new SourceException("Файл курсов превышает 2 МиБ");
            return mapper.readValue(data, RateSnapshot.class);
        } catch (IOException | IllegalArgumentException ex) {
            throw new SourceException("Нет корректного файла курсов за " + date, ex);
        }
    }
}
