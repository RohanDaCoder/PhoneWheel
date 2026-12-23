#pragma once

#include "scssdk_telemetry.h"

bool telemetry_sub_start(const scs_telemetry_init_params_v100_t &params);
void telemetry_sub_stop(void);
