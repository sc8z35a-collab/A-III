# Converts a compiled SPIR-V binary file into a C++ uint32_t array header.
# Invoked via: cmake -DINPUT=... -DOUTPUT=... -DSYMBOL=... -P bin2header.cmake
file(READ "${INPUT}" HEX_CONTENT HEX)
string(LENGTH "${HEX_CONTENT}" HEX_LEN)
math(EXPR WORD_COUNT "${HEX_LEN} / 8")

set(OUT_CONTENT "#pragma once\n#include <cstdint>\n#include <cstddef>\n\n")
string(APPEND OUT_CONTENT "alignas(4) static constexpr uint32_t ${SYMBOL}[] = {\n")

set(COL 0)
set(LINE "    ")
math(EXPR LAST_IDX "${WORD_COUNT} - 1")
foreach(IDX RANGE 0 ${LAST_IDX})
    math(EXPR POS "${IDX} * 8")
    string(SUBSTRING "${HEX_CONTENT}" ${POS} 8 W)
    # Little-endian byte swap from file byte order to uint32_t literal
    string(SUBSTRING "${W}" 0 2 B0)
    string(SUBSTRING "${W}" 2 2 B1)
    string(SUBSTRING "${W}" 4 2 B2)
    string(SUBSTRING "${W}" 6 2 B3)
    string(APPEND LINE "0x${B3}${B2}${B1}${B0}u, ")
    math(EXPR COL "${COL} + 1")
    if(COL EQUAL 8)
        string(APPEND OUT_CONTENT "${LINE}\n")
        set(LINE "    ")
        set(COL 0)
    endif()
endforeach()

if(NOT COL EQUAL 0)
    string(APPEND OUT_CONTENT "${LINE}\n")
endif()

string(APPEND OUT_CONTENT "};\n")
string(APPEND OUT_CONTENT "static constexpr size_t ${SYMBOL}_size_bytes = sizeof(${SYMBOL});\n")

file(WRITE "${OUTPUT}" "${OUT_CONTENT}")
