package com.sonycompanion.core.ptp

/**
 * Standard ISO 15740 PTP and Sony vendor extension constants.
 */
object PtpConstants {
    const val SONY_USB_VENDOR_ID = 0x054C
    const val PTPIP_DEFAULT_PORT = 15740
    const val SSH_ACCESS_AUTHEN_PORT = 22
    const val DEFAULT_CAMERA_DIRECT_IP = "192.168.122.1"

    // USB PTP Container Types
    const val CONTAINER_COMMAND: Short = 0x0001
    const val CONTAINER_DATA: Short = 0x0002
    const val CONTAINER_RESPONSE: Short = 0x0003
    const val CONTAINER_EVENT: Short = 0x0004

    // Standard PTP Operations
    const val OP_GET_DEVICE_INFO: Short = 0x1001
    const val OP_OPEN_SESSION: Short = 0x1002
    const val OP_CLOSE_SESSION: Short = 0x1003
    const val OP_GET_STORAGE_IDS: Short = 0x1004
    const val OP_GET_OBJECT_HANDLES: Short = 0x1007
    const val OP_GET_OBJECT_INFO: Short = 0x1008
    const val OP_GET_OBJECT: Short = 0x1009
    const val OP_GET_THUMB: Short = 0x100A
    const val OP_GET_DEVICE_PROP_DESC: Short = 0x1014
    const val OP_GET_DEVICE_PROP_VALUE: Short = 0x1015
    const val OP_SET_DEVICE_PROP_VALUE: Short = 0x1016
    const val OP_GET_PARTIAL_OBJECT: Short = 0x101B

    // Standard PTP Response Codes
    const val RESP_OK = 0x2001
    const val RESP_GENERAL_ERROR = 0x2002
    const val RESP_SESSION_NOT_OPEN = 0x2003
    const val RESP_OPERATION_NOT_SUPPORTED = 0x2005
    const val RESP_DEVICE_PROP_NOT_SUPPORTED = 0x200A
    const val RESP_ACCESS_DENIED = 0x200F
    const val RESP_DEVICE_BUSY = 0x2019
    const val RESP_INVALID_DEVICE_PROP_FORMAT = 0x201B
    const val RESP_INVALID_DEVICE_PROP_VALUE = 0x201C
    const val RESP_INVALID_PARAMETER = 0x201D
    const val RESP_SESSION_ALREADY_OPEN = 0x201E

    // Common Object Format Codes
    const val FORMAT_ASSOCIATION = 0x3001
    const val FORMAT_EXIF_JPEG = 0x3801
    const val FORMAT_HEIF = 0x3812
    const val FORMAT_SONY_RAW = 0xB101
    const val FORMAT_SONY_HEIF = 0xB110
    const val FORMAT_MP4 = 0xB982
    const val FORMAT_MPEG = 0x300B
    const val FORMAT_ASF = 0x300C

    // Sony Vendor Operations (PC Remote / Camera Remote Command)
    const val OP_SONY_SDIO_CONNECT: Short = 0x9201.toShort()
    const val OP_SONY_SDIO_GET_EXT_DEVICE_INFO: Short = 0x9202.toShort()
    const val OP_SONY_SET_CONTROL_DEVICE_A: Short = 0x9205.toShort()
    const val OP_SONY_SET_CONTROL_DEVICE_B: Short = 0x9207.toShort()
    const val OP_SONY_GET_ALL_EXT_DEVICE_PROP_INFO: Short = 0x9209.toShort()
    const val OP_SONY_SET_CONTENTS_TRANSFER_MODE: Short = 0x9212.toShort()
    const val OP_SONY_GET_PARTIAL_LARGE_OBJECT: Short = 0x9219.toShort()
    const val OP_SONY_GET_CAPTURED_DATE_LIST: Short = 0x923B.toShort()
    const val OP_SONY_GET_CONTENTS_INFO_LIST: Short = 0x923C.toShort()
    const val OP_SONY_GET_CONTENTS_DATA: Short = 0x923D.toShort()
    const val OP_SONY_GET_CONTENTS_COMPRESSED_DATA: Short = 0x923E.toShort()

    const val SONY_COMPRESSED_THUMBNAIL = 1
    const val SONY_COMPRESSED_SCREENNAIL = 2

    // Sony Live View & SDIO Protocol Constants
    val LIVE_VIEW_OBJECT_HANDLE: Int = 0xFFFFC002.toInt()
    const val SDIO_PROTOCOL_V2 = 0x00C8
    const val SDIO_PROTOCOL_V3 = 0x012C

    // Sony Vendor Event Codes
    const val EVENT_PTP_DEVICE_PROP_CHANGED = 0x4006
    const val EVENT_SONY_OBJECT_ADDED = 0xC201
    const val EVENT_SONY_CAPTURE_COMPLETE = 0xC202
    const val EVENT_SONY_PROPERTY_CHANGED = 0xC203

    // Sony PTP v3 Creative Look & White Balance Device Property Codes
    const val DPC_WHITE_BALANCE = 0x5005
    const val DPC_F_NUMBER = 0x5007
    const val DPC_FOCUS_MODE = 0x500A
    const val DPC_SONY_CREATIVE_LOOK = 0xD0FA
    const val DPC_SONY_CREATIVE_LOOK_CONTRAST = 0xD0FB
    const val DPC_SONY_CREATIVE_LOOK_HIGHLIGHTS = 0xD0FC
    const val DPC_SONY_CREATIVE_LOOK_SHADOWS = 0xD0FD
    const val DPC_SONY_CREATIVE_LOOK_FADE = 0xD0FE
    const val DPC_SONY_CREATIVE_LOOK_SATURATION = 0xD0FF
    const val DPC_SONY_CREATIVE_LOOK_SHARPNESS = 0xD100
    const val DPC_SONY_CREATIVE_LOOK_SHARPNESS_RANGE = 0xD101
    const val DPC_SONY_CREATIVE_LOOK_CLARITY = 0xD102
    const val DPC_SONY_EXPOSURE_PROGRAM = 0x500E
    const val DPC_EXPOSURE_COMP = 0x5010
    const val DPC_SONY_LOG_SELECT_LUT = 0xD03C
    const val DPC_SONY_PP_USER_LUT = 0xD0CC
    const val DPC_SONY_PP_BLACK_LEVEL = 0xD0E0
    const val DPC_SONY_PP_GAMMA = 0xD0E1
    const val DPC_SONY_PP_BLACK_GAMMA_RANGE = 0xD0E2
    const val DPC_SONY_PP_BLACK_GAMMA_LEVEL = 0xD0E3
    const val DPC_SONY_PP_KNEE_MODE = 0xD0E4
    const val DPC_SONY_PP_KNEE_AUTO_MAX_POINT = 0xD0E5
    const val DPC_SONY_PP_KNEE_AUTO_SENSITIVITY = 0xD0E6
    const val DPC_SONY_PP_KNEE_MANUAL_POINT = 0xD0E7
    const val DPC_SONY_PP_KNEE_MANUAL_SLOPE = 0xD0E8
    const val DPC_SONY_PP_COLOR_MODE = 0xD0E9
    const val DPC_SONY_PP_SATURATION = 0xD0EA
    const val DPC_SONY_PP_COLOR_PHASE = 0xD0EB
    const val DPC_SONY_PP_COLOR_DEPTH_RED = 0xD0EC
    const val DPC_SONY_PP_COLOR_DEPTH_GREEN = 0xD0ED
    const val DPC_SONY_PP_COLOR_DEPTH_BLUE = 0xD0EE
    const val DPC_SONY_PP_COLOR_DEPTH_CYAN = 0xD0EF
    const val DPC_SONY_PP_COLOR_DEPTH_MAGENTA = 0xD0F0
    const val DPC_SONY_PP_COLOR_DEPTH_YELLOW = 0xD0F1
    const val DPC_SONY_PP_DETAIL_LEVEL = 0xD0F2
    const val DPC_SONY_PP_DETAIL_ADJUST_MODE = 0xD0F3
    const val DPC_SONY_PP_DETAIL_VH_BALANCE = 0xD0F4
    const val DPC_SONY_PP_DETAIL_BW_BALANCE = 0xD0F5
    const val DPC_SONY_PP_DETAIL_LIMIT = 0xD0F6
    const val DPC_SONY_PP_DETAIL_CRISPENING = 0xD0F7
    const val DPC_SONY_PP_DETAIL_HI_LIGHT = 0xD0F8
    const val DPC_SONY_PP_COPY = 0xD0F9
    const val DPC_SONY_PP_ACTIVE_STATUS = 0xD107
    const val DPC_SONY_CREATIVE_LOOK_ACTIVE_STATUS = 0xD108
    const val DPC_SONY_HLG_STILL_IMAGE = 0xD15D
    const val DPC_SONY_LOG_SHOOTING_SUB = 0xD196
    const val DPC_SONY_EXPOSURE_MODE = 0xD201
    const val DPC_SONY_F_NUMBER = 0xD20C
    const val DPC_SONY_SHUTTER_SPEED = 0xD20D
    const val DPC_SONY_EXPOSURE_COMP = 0xD20E
    const val DPC_SONY_COLOR_TEMP = 0xD20F
    const val DPC_SONY_WB_GM = 0xD210
    const val DPC_SONY_FOCUS_INDICATION = 0xD213
    const val DPC_SONY_OBJECT_IN_MEMORY = 0xD215
    const val DPC_SONY_BATTERY_LEVEL = 0xD218
    const val DPC_SONY_FOCUS_MODE = 0xD21B
    const val DPC_SONY_WB_AB = 0xD21C
    const val DPC_SONY_DRIVE_MODE = 0xD21D
    const val DPC_SONY_ISO = 0xD21E
    const val DPC_SONY_RECORDING_STATE = 0xD21F
    const val DPC_SONY_LIVE_VIEW_STATUS = 0xD221
    const val DPC_SONY_FOCUS_AREA = 0xD226
    const val DPC_SONY_TOUCH_FOCUS_LEGACY = 0xD2CE
    const val DPC_SONY_TOUCH_FOCUS = 0xD2DC
    const val DPC_SONY_PICTURE_PROFILE = 0xD23F
    const val DPC_SONY_CREATIVE_STYLE = 0xD240
    const val DPC_SONY_REMAINING_SHOTS = 0xD249
    const val DPC_SONY_CAPTURE_BUSY = 0xD1DA

    // Sony SDIO_ControlDeviceB (0x9207) Remote & Wi-Fi Control Codes
    const val CTRL_SONY_S1_SHUTTER = 0xD2C1
    const val CTRL_SONY_S2_SHUTTER = 0xD2C2
    const val CTRL_SONY_MOVIE_REC = 0xD2C8
    const val CTRL_SONY_AF_ON = 0xD2C9
    const val CTRL_SONY_TOUCH_FOCUS = 0xD2DC
    const val CTRL_SONY_REMOTE_TOUCH = 0xD2E4
    const val CTRL_SONY_CANCEL_REMOTE_TOUCH = 0xD2E5
    const val CTRL_SONY_WIFI_POWER_OFF = 0xD2E8
    const val CTRL_SONY_WIFI_DIRECT_MODE_OFF = 0xD308

    const val CTRL_BUTTON_UP = 1
    const val CTRL_BUTTON_DOWN = 2

    // Sony 0x9209 CrPropertyEnableFlag values
    const val PROP_ENABLE_FALSE = 0
    const val PROP_ENABLE_TRUE = 1
    const val PROP_ENABLE_DISPLAY_ONLY = 2
    const val PROP_ENABLE_SET_ONLY = 3

    // Sony 0xD15D HLG Still Image values
    const val HLG_STILL_OFF = 1L
    const val HLG_STILL_ON = 2L
}
