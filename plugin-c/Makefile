# Build the PhoneWheel SCS plugin DLL (x64) with MinGW-w64.
# Mirrors the official SDK example build: gcc for the shared C modules,
# g++ for the plugin sources (the SDK headers are C++), .def for exports.
# Run from the repository root:  make -f plugin-c/Makefile && make -f plugin-c/Makefile test

CXX ?= g++
CC  ?= gcc

CFLAGS   := -O2 -std=c11 -Wall -Wextra
CXXFLAGS := -O2 -std=c++17 -Wall -Wextra
INCLUDES := -Ibridge-c -Iplugin-c -Iplugin-c/scs-sdk/include
LDFLAGS  := -shared -static -static-libgcc -static-libstdc++

C_SRC   := bridge-c/state.c bridge-c/protocol.c bridge-c/udp.c bridge-c/beacon.c
CXX_SRC := plugin-c/plugin_main.cpp plugin-c/input_device.cpp \
           plugin-c/telemetry_sub.cpp plugin-c/bridge_glue.cpp

BUILD   := plugin-c/build
OBJ := $(addprefix $(BUILD)/,$(notdir $(C_SRC:.c=.o)) $(notdir $(CXX_SRC:.cpp=.o)))
DLL := plugin-c/phonewheel-scs.dll

all: $(DLL)

$(DLL): $(OBJ) plugin-c/phonewheel-scs.def
	$(CXX) $(LDFLAGS) -o $@ plugin-c/phonewheel-scs.def $(OBJ) -lws2_32

$(BUILD)/%.o: bridge-c/%.c | $(BUILD)
	$(CC) $(CFLAGS) $(INCLUDES) -c -o $@ $<

$(BUILD)/%.o: plugin-c/%.cpp | $(BUILD)
	$(CXX) $(CXXFLAGS) $(INCLUDES) -c -o $@ $<

$(BUILD):
	mkdir -p $(BUILD)

test: plugin-c/test_mock.cpp $(DLL)
	$(CXX) -O2 -std=c++17 -Wall -Wextra $(INCLUDES) -o $(BUILD)/test_mock.exe plugin-c/test_mock.cpp -lws2_32
	$(BUILD)/test_mock.exe $(DLL)

clean:
	rm -rf $(BUILD) $(DLL)

.PHONY: all test clean
