package com.ruoyi.framework.web.exception;

import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.validation.BindException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingPathVariableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;
import com.ruoyi.common.constant.HttpStatus;
import com.ruoyi.common.core.domain.AjaxResult;
import com.ruoyi.common.core.text.Convert;
import com.ruoyi.common.exception.DemoModeException;
import com.ruoyi.common.exception.ServiceException;
import com.ruoyi.common.utils.StringUtils;
import com.ruoyi.common.utils.html.EscapeUtil;
import com.ruoyi.tianwen.service.impl.TianwenOpsAlertService;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * 全局异常处理器
 * 
 * @author ruoyi
 */
@RestControllerAdvice
public class GlobalExceptionHandler
{
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @Autowired(required = false)
    private TianwenOpsAlertService opsAlertService;

    /**
     * 权限校验异常
     */
    @ExceptionHandler(AccessDeniedException.class)
    public AjaxResult handleAccessDeniedException(AccessDeniedException e, HttpServletRequest request)
    {
        String requestURI = request.getRequestURI();
        log.error("请求地址'{}',权限校验失败'{}'", requestURI, e.getMessage());
        return AjaxResult.error(HttpStatus.FORBIDDEN, "没有权限，请联系管理员授权");
    }

    /**
     * 请求方式不支持
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public AjaxResult handleHttpRequestMethodNotSupported(HttpRequestMethodNotSupportedException e,
            HttpServletRequest request)
    {
        String requestURI = request.getRequestURI();
        log.error("请求地址'{}',不支持'{}'请求", requestURI, e.getMethod());
        return AjaxResult.error(e.getMessage());
    }

    /**
     * 业务异常
     */
    @ExceptionHandler(ServiceException.class)
    public AjaxResult handleServiceException(ServiceException e, HttpServletRequest request)
    {
        log.error(e.getMessage(), e);
        Integer code = e.getCode();
        return StringUtils.isNotNull(code) ? AjaxResult.error(code, e.getMessage()) : AjaxResult.error(e.getMessage());
    }

    /**
     * 请求路径中缺少必需的路径变量
     */
    @ExceptionHandler(MissingPathVariableException.class)
    public AjaxResult handleMissingPathVariableException(MissingPathVariableException e, HttpServletRequest request)
    {
        String requestURI = request.getRequestURI();
        log.error("请求路径中缺少必需的路径变量'{}',发生系统异常.", requestURI, e);
        return AjaxResult.error(String.format("请求路径中缺少必需的路径变量[%s]", e.getVariableName()));
    }

    /**
     * 请求体缺失或 JSON 格式非法（返回 400，不触发 500 告警）。
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<AjaxResult> handleHttpMessageNotReadable(HttpMessageNotReadableException e)
    {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(AjaxResult.error(HttpStatus.BAD_REQUEST, "请求体不能为空或 JSON 格式无效"));
    }

    /**
     * 静态资源或路由未匹配（返回 404，不触发 500 告警）。
     */
    @ExceptionHandler({ NoResourceFoundException.class, NoHandlerFoundException.class })
    public ResponseEntity<AjaxResult> handleNotFound(Exception e)
    {
        return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(AjaxResult.error(HttpStatus.NOT_FOUND, "请求的资源不存在"));
    }

    /**
     * 缺少必填查询参数或请求头绑定失败（返回 400，不触发 500 告警）。
     */
    @ExceptionHandler({ MissingServletRequestParameterException.class, ServletRequestBindingException.class })
    public ResponseEntity<AjaxResult> handleMissingParam(Exception e)
    {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(AjaxResult.error(HttpStatus.BAD_REQUEST, "缺少必要请求参数"));
    }

    /**
     * 请求媒体类型不支持或不可接受。
     */
    @ExceptionHandler({ HttpMediaTypeNotSupportedException.class, HttpMediaTypeNotAcceptableException.class })
    public ResponseEntity<AjaxResult> handleMediaType(Exception e)
    {
        return ResponseEntity.status(HttpStatus.UNSUPPORTED_TYPE)
                .body(AjaxResult.error(HttpStatus.UNSUPPORTED_TYPE, "不支持的请求内容类型"));
    }

    /**
     * 文件上传大小超限或 multipart 格式错误。
     */
    @ExceptionHandler({ MultipartException.class, MaxUploadSizeExceededException.class })
    public ResponseEntity<AjaxResult> handleMultipart(Exception e)
    {
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(AjaxResult.error(HttpStatus.BAD_REQUEST, "上传文件格式无效或超出大小限制"));
    }

    /**
     * 客户端主动断开流式连接（音频/图片加载中断）静默忽略，不记录 500 告警。
     */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    public ResponseEntity<Void> handleClientAbort(AsyncRequestNotUsableException e)
    {
        return ResponseEntity.noContent().build();
    }

    /**
     * 请求参数类型不匹配
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public AjaxResult handleMethodArgumentTypeMismatchException(MethodArgumentTypeMismatchException e, HttpServletRequest request)
    {
        String requestURI = request.getRequestURI();
        String value = Convert.toStr(e.getValue());
        if (StringUtils.isNotEmpty(value))
        {
            value = EscapeUtil.clean(value);
        }
        String requiredType = e.getRequiredType() != null ? e.getRequiredType().getSimpleName() : "有效类型";
        log.warn("请求参数类型不匹配'{}': param={}", requestURI, e.getName());
        return AjaxResult.error(HttpStatus.BAD_REQUEST,
                String.format("请求参数类型不匹配，参数[%s]要求类型为：'%s'，但输入值为：'%s'", e.getName(), requiredType, value));
    }

    /**
     * 拦截未知的运行时异常并触发节流运维告警。
     */
    @ExceptionHandler(RuntimeException.class)
    public AjaxResult handleRuntimeException(RuntimeException e, HttpServletRequest request)
    {
        String requestURI = request.getRequestURI();
        log.error("请求地址'{}',发生未知异常.", requestURI, e);
        notifyUncaughtError(request, e);
        return AjaxResult.error(HttpStatus.ERROR, "系统服务暂时繁忙，请稍后重试");
    }

    /**
     * 系统异常并触发节流运维告警。
     */
    @ExceptionHandler(Exception.class)
    public AjaxResult handleException(Exception e, HttpServletRequest request)
    {
        String requestURI = request.getRequestURI();
        log.error("请求地址'{}',发生系统异常.", requestURI, e);
        notifyUncaughtError(request, e);
        return AjaxResult.error(HttpStatus.ERROR, "系统服务暂时繁忙，请稍后重试");
    }

    /**
     * 将未捕获的服务端异常异步上报至运维告警通道（内置 5 分钟冷却节流，路径数字与长 ID 归一化防击穿）。
     *
     * @param request HTTP 请求对象
     * @param ex 捕获到的异常对象
     */
    private void notifyUncaughtError(HttpServletRequest request, Throwable ex)
    {
        if (opsAlertService == null || request == null || ex == null)
        {
            return;
        }
        try
        {
            String cfIp = request.getHeader("CF-Connecting-IP");
            String xff = request.getHeader("X-Forwarded-For");
            String clientIp = (cfIp != null && !cfIp.isBlank())
                    ? cfIp.trim()
                    : ((xff != null && !xff.isBlank()) ? xff.split(",")[0].trim() : request.getRemoteAddr());
            String normalizedUri = normalizeAlertPath(request.getRequestURI());
            opsAlertService.notifyServerError(request.getMethod(), normalizedUri, clientIp, ex);
        }
        catch (Exception ignored)
        {
            // 告警异常不影响原错误响应返回
        }
    }

    private static String normalizeAlertPath(String uri)
    {
        if (uri == null || uri.isBlank())
        {
            return "/";
        }
        String[] parts = uri.split("/");
        StringBuilder sb = new StringBuilder();
        for (String p : parts)
        {
            if (p.isEmpty()) continue;
            sb.append('/');
            if (p.matches("^\\d{3,}$") || p.matches("^[A-Za-z0-9_-]{24,}$"))
            {
                sb.append("{id}");
            }
            else
            {
                sb.append(p);
            }
        }
        return sb.length() == 0 ? "/" : sb.toString();
    }

    /**
     * 自定义验证异常
     */
    @ExceptionHandler(BindException.class)
    public AjaxResult handleBindException(BindException e)
    {
        log.warn("参数绑定异常: {}", e.getMessage());
        String message = e.getAllErrors().isEmpty() ? "请求参数校验失败" : e.getAllErrors().get(0).getDefaultMessage();
        return AjaxResult.error(HttpStatus.BAD_REQUEST, message);
    }

    /**
     * 自定义验证异常
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public Object handleMethodArgumentNotValidException(MethodArgumentNotValidException e)
    {
        log.warn("参数校验异常: {}", e.getMessage());
        FieldError fieldError = e.getBindingResult().getFieldError();
        String message = fieldError != null ? fieldError.getDefaultMessage() : "请求参数校验失败";
        return AjaxResult.error(HttpStatus.BAD_REQUEST, message);
    }

    /**
     * 演示模式异常
     */
    @ExceptionHandler(DemoModeException.class)
    public AjaxResult handleDemoModeException(DemoModeException e)
    {
        return AjaxResult.error("演示模式，不允许操作");
    }
}
