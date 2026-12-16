package com.smartcut.data;

import com.smartcut.core.Problem;

final class CoreJsonRoundTrip {
    private CoreJsonRoundTrip() {}

    static Problem copy(Problem p) {
        return CoreJson.problemFromJson(Json.obj(CoreJson.problemToJson(p).toString()));
    }
}
