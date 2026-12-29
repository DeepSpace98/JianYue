if (typeof performance === "undefined") globalThis.performance = { now: () => Date.now() };

let Module;
const engineReady = new Promise((resolve, reject) => {
    Module = loadBergamot({
        print() {},
        printErr() {},
        onAbort: reject,
        onRuntimeInitialized: () => resolve("ready"),
        instantiateWasm(imports, accept) {
            android.consumeNamedDataAsArrayBuffer("engine")
                .then(bytes => WebAssembly.instantiate(bytes, imports))
                .then(result => accept(result.instance, result.module))
                .catch(reject);
            return {};
        }
    });
});

const weights = {};
// Only one small block is in transit at a time, even for the 42 MiB model.
async function addWeights(name, offset, size) {
    if (offset === 0) {
        weights[name] = new Module.AlignedMemory(size, name === "model" ? 256 : 64);
    }
    const bytes = await android.consumeNamedDataAsArrayBuffer(name + offset);
    weights[name].getByteArrayView().set(new Uint8Array(bytes), offset);
    return "loaded";
}

let translationModel;
let translationService;
function prepareModel() {
    const vocabulary = new Module.AlignedMemoryList();
    vocabulary.push_back(weights.srcvocab);
    vocabulary.push_back(weights.trgvocab);
    const settings = [
        "beam-size: 4",
        "normalize: 1.0",
        "cpu-threads: 0",
        "gemm-precision: int8shiftAlphaAll",
        "skip-cost: false",
        "alignment: soft",
        "quiet: true",
        "quiet-translation: true",
        "max-length-break: 128",
        "mini-batch-words: 256",
        "workspace: 64",
        "max-length-factor: 2.0"
    ].join("\n");
    translationService = new Module.BlockingService({cacheSize: 0});
    translationModel = new Module.TranslationModel("en", "zh-Hans", settings, weights.model, weights.lex, vocabulary, null);
    return "ready";
}

async function translateBatch(name) {
    const bytes = await android.consumeNamedDataAsArrayBuffer(name);
    const texts = JSON.parse(String.fromCharCode(...new Uint16Array(bytes)));
    const input = new Module.VectorString();
    const options = new Module.VectorResponseOptions();
    let responses;
    try {
        for (const text of texts) {
            input.push_back(text);
            options.push_back({alignment: true, html: false, qualityScores: false});
        }
        responses = translationService.translate(translationModel, input, options);
        const output = [];
        for (let i = 0; i < texts.length; i++) {
            const response = responses.get(i);
            output.push(response.getTranslatedText());
            response.delete();
        }
        return JSON.stringify(output);
    } finally {
        if (responses) responses.delete();
        options.delete();
        input.delete();
    }
}
