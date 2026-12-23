# Build the PhoneWheel SCS plugin DLL (x64) with MinGW-w64 g++.
# The whole DLL is C++17 (the SCS SDK headers are C++ too), .def for exports.
# Run from the repository root:  make -f plugin/Makefile && make -f plugin/Makefile test

CXX ?= g++

CXXFLAGS := -O2 -std=c++17 -Wall -Wextra
INCLUDES := -Iplugin/link -Iplugin -Iplugin/scs-sdk/include
LDFLAGS  := -shared -static -static-libgcc -static-libstdc++

CXX_SRC := plugin/link/state.cpp plugin/link/protocol.cpp \
           plugin/link/udp.cpp plugin/link/beacon.cpp \
           plugin/plugin_main.cpp plugin/input_device.cpp \
           plugin/telemetry_sub.cpp plugin/bridge_glue.cpp

BUILD   := plugin/build
OBJ := $(addprefix $(BUILD)/,$(notdir $(CXX_SRC:.cpp=.o)))
DLL := plugin/phonewheel-scs.dll

all: $(DLL)

$(DLL): $(OBJ) plugin/phonewheel-scs.def
	$(CXX) $(LDFLAGS) -o $@ plugin/phonewheel-scs.def $(OBJ) -lws2_32

$(BUILD)/%.o: plugin/link/%.cpp | $(BUILD)
	$(CXX) $(CXXFLAGS) $(INCLUDES) -c -o $@ $<

$(BUILD)/%.o: plugin/%.cpp | $(BUILD)
	$(CXX) $(CXXFLAGS) $(INCLUDES) -c -o $@ $<

$(BUILD):
	mkdir -p $(BUILD)

test: plugin/test_mock.cpp $(DLL)
	$(CXX) -O2 -std=c++17 -Wall -Wextra $(INCLUDES) -o $(BUILD)/test_mock.exe plugin/test_mock.cpp -lws2_32
	$(BUILD)/test_mock.exe $(DLL)

clean:
	rm -rf $(BUILD) $(DLL)

.PHONY: all test clean
