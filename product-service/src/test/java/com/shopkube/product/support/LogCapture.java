package com.shopkube.product.support;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.core.read.ListAppender;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.LoggerFactory;

/** Captures every log event (all loggers) so tests can prove nothing sensitive is logged (SEC-7). */
public final class LogCapture implements AutoCloseable {

    private final Logger root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();
    private final Level previous;

    public LogCapture() {
        previous = root.getLevel();
        attach();
    }

    /** (Re-)attaches the capture; Spring Boot resets Logback while it starts, which detaches appenders. */
    public void attach() {
        root.setLevel(Level.DEBUG);
        appender.start();
        root.addAppender(appender);   // no-op when already attached
    }

    public List<ILoggingEvent> events() {
        return new ArrayList<>(appender.list);
    }

    public List<ILoggingEvent> appEvents() {
        return events().stream().filter(e -> e.getLoggerName().startsWith("com.shopkube.product")).toList();
    }

    /** Everything an event could leak: message, arguments, MDC and exception text. */
    public static String text(List<ILoggingEvent> events) {
        StringBuilder sb = new StringBuilder();
        for (ILoggingEvent e : events) {
            sb.append(e.getFormattedMessage()).append('\n');
            sb.append(e.getMessage()).append('\n');
            if (e.getArgumentArray() != null) {
                for (Object a : e.getArgumentArray()) {
                    sb.append(a).append('\n');
                }
            }
            sb.append(e.getMDCPropertyMap()).append('\n');
            for (IThrowableProxy t = e.getThrowableProxy(); t != null; t = t.getCause()) {
                sb.append(t.getClassName()).append(": ").append(t.getMessage()).append('\n');
            }
        }
        return sb.toString();
    }

    @Override
    public void close() {
        root.detachAppender(appender);
        root.setLevel(previous);
        appender.stop();
    }
}
