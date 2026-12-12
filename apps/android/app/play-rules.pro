# silence.cpp calls accept by name on the Kotlin SAM, including its generated implementations.
-keep interface com.metrix.writer.SilenceBatch {
    boolean accept(byte[], int);
}
