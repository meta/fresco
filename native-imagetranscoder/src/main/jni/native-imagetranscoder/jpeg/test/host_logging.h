/*
 * Copyright (c) Meta Platforms, Inc. and affiliates.
 *
 * This source code is licensed under the MIT license found in the
 * LICENSE file in the root directory of this source tree.
 */

// Host stand-in for logging.h, which needs <android/log.h>.
#ifndef _LOGGING_H_
#define _LOGGING_H_

#define LOGD(...)
#define LOGI(...)
#define LOGW(...)
#define LOGE(...)

#endif /* _LOGGING_H_ */
