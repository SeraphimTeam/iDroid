// SPDX-License-Identifier: GPL-3.0-or-later
package android.content;

public final class Context {
    private final Object service;
    public Context(Object service) { this.service = service; }
    public Context getApplicationContext() { return this; }
    public <T> T getSystemService(Class<T> type) { return type.cast(service); }
}
