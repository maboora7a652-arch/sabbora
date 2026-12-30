# Reader of handwritten problems

[Write2Math v4](https://huggingface.co/J2006/write2math-texteller-finetuned-v4) by J2006 (MIT), trained further from [TexTeller 3](https://huggingface.co/OleehyO/TexTeller) (Apache 2.0). It turns a picture of one line of handwriting into LaTeX. The laptop app runs it with ONNX Runtime; nothing goes over the network.

| File | What it does |
|---|---|
| `encoder.onnx` | looks at the picture |
| `cross.onnx` | gets that ready for the decoder |
| `decoder.onnx` | writes one sign after another |
| `tokenizer.json` | the signs |

These are 318 MB, so they are not among the sources. An installed Sabbora fetches them when a problem is first read. To read problems with a Sabbora that runs from the sources, put the four files of the [reader-1 release](https://github.com/maboora7a652-arch/sabbora/releases/tag/reader-1) here. `ReaderFiles.kt` has their checksums.

On 28 handwritten lines of electrical engineering it read 20 to 22 exactly, depending on how strictly spacing and small signs are compared.
