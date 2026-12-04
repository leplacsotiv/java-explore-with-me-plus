package ru.practicum.stats.common;

import org.apache.avro.io.EncoderFactory;
import org.apache.avro.specific.SpecificDatumWriter;
import org.apache.avro.specific.SpecificRecordBase;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.serialization.Serializer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

public class AvroSerializer<T extends SpecificRecordBase> implements Serializer<T> {
    @Override
    public byte[] serialize(String topic, T value) {
        if (value == null) {
            return null;
        }
        try (ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            var encoder = EncoderFactory.get().binaryEncoder(output, null);
            new SpecificDatumWriter<T>(value.getSchema()).write(value, encoder);
            encoder.flush();
            return output.toByteArray();
        } catch (IOException exception) {
            throw new SerializationException("Unable to encode Avro for " + topic, exception);
        }
    }
}
