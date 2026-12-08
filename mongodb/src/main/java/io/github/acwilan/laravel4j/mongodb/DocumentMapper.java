package io.github.acwilan.laravel4j.mongodb;

import org.bson.Document;

/** Maps an application document model to and from BSON. The repository owns the _id field. */
public interface DocumentMapper<T> {
    Document write(T model);

    T read(Document document);
}
