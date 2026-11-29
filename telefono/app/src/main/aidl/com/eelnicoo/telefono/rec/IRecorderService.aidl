package com.eelnicoo.telefono.rec;

// Servicio que Shizuku arranca con permisos de ADB para grabar el audio de la llamada.
interface IRecorderService {
    // Lo llama Shizuku al cerrar el servicio (número de transacción reservado).
    void destroy() = 16777114;

    // Empieza a grabar en el archivo que se le pasa. Devuelve null si va bien, o el error.
    String start(in ParcelFileDescriptor file) = 1;

    void stop() = 2;

    int maxAmplitude() = 3;

    // Diagnóstico: con qué usuario corre y si tiene el permiso de grabar llamadas.
    String info() = 4;
}
