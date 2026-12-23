# Build the PhoneWheel SCS plugin DLL (x64) with MinGW-w64 g++.
# The whole DLL is C++17 (the SCS SDK headers are C++ too), .def for exports.
# Run from the repository root:  make -f plugin-c/Makefile && make -f plugin-c/Makefile test

CXX ?= g++

CXXFLAGS := -O2 -std=c++17 -Wall -Wextra
INCLUDES := -Iplugin-c/link -Iplugin-c -Iplugin-c/scs-sdk/include
LDFLAGS  := -shared -static -static-libgcc -static-libstdc++

CXX_SRC := plugin-c/link/state.cpp plugin-c/link/protocol.cpp \
           plugin-c/link/udp.cpp plugin-c/link/beacon.cpp \
           plugin-c/plugin_main.cpp plugin-c/input_device.cpp \
           plugin-c/telemetry_sub.cpp plugin-c/bridge_glue.cpp

BUILD   := plugin-c/build
OBJ := $(addprefix $(BUILD)/,$(notdir $(CXX_SRC:.cpp=.o)))
DLL := plugin-c/phonewheel-scs.dll

all: $(DLL)

$(DLL): $(OBJ) plugin-c/phonewheel-scs.def
	$(CXX) $(LDFLAGS) -o $@ plugin-c/phonewheel-scs.def $(OBJ) -lws2_32

$(BUILD)/%.o: plugin-c/link/%.cpp | $(BUILD)
	$(CXX) $(CXXFLAGS) $(INCLUDES) -c -o $@ $<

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
